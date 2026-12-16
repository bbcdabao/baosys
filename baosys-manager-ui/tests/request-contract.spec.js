import { test, expect } from '@playwright/test'

const endpoint = '/api/contract'
const failure = {
  code: 'USER_409_001',
  message: '账户名称已存在',
  traceId: 'duplicate-user-trace',
  data: null,
  timestamp: '2026-11-29T00:00:00Z'
}

test.beforeEach(async ({ page }) => {
  await page.route('**/csrf', (route) => route.fulfill({ json: { enabled: false } }))
  await page.goto('/baosys-manager/tests/request-harness.html')
  await page.waitForFunction(() => window.requestHarness)
})

async function requestFailure(page, { method = 'get', args = [endpoint] } = {}) {
  return page.evaluate(
    async ({ method, args }) => {
      const { api } = window.requestHarness
      try {
        await api[method](...args)
        return { failed: false }
      } catch (error) {
        return {
          failed: error instanceof api.RequestError,
          message: error.message,
          status: error.status,
          code: error.code,
          traceId: error.traceId
        }
      }
    },
    { method, args }
  )
}

for (const status of [409, 200]) {
  test(`business error preserves its contract with HTTP ${status}`, async ({ page }) => {
    await page.route('**/api/contract', (route) => route.fulfill({ status, json: failure }))
    expect(await requestFailure(page)).toEqual({
      failed: true,
      message: failure.message,
      status,
      code: failure.code,
      traceId: failure.traceId
    })
  })
}

test('successful envelopes still unwrap their payload', async ({ page }) => {
  await page.route('**/api/contract', (route) =>
    route.fulfill({ json: { code: 'SUCCESS', data: null } })
  )
  expect(await page.evaluate(() => window.requestHarness.api.get('/api/contract'))).toBeNull()
})

for (const status of [401, 503]) {
  test(`CSRF failure ${status} retains its own error contract without sending or replaying the write`, async ({
    page
  }) => {
    let writes = 0,
      refreshes = 0
    await page.route('**/csrf', (route) => route.fulfill({ status, json: failure }))
    await page.route('**/api/contract', (route) => {
      writes++
      return route.fulfill({ json: { code: 'SUCCESS', data: null } })
    })
    await page.route('**/browser-auth/refresh', (route) => {
      refreshes++
      return route.fulfill({ json: { code: 'SUCCESS', data: null } })
    })
    expect(await requestFailure(page, { method: 'post', args: [endpoint, {}] })).toEqual({
      failed: true,
      message: failure.message,
      status,
      code: failure.code,
      traceId: failure.traceId
    })
    expect(writes).toBe(0)
    expect(refreshes).toBe(0)
  })
}

for (const [label, status, contentType, body] of [
  ['HTML error', 502, 'text/html', '<h1>Bad gateway</h1>'],
  ['invalid JSON error', 500, 'application/json', '{broken'],
  ['null error', 400, 'application/json', 'null'],
  [
    'invalid metadata',
    409,
    'application/json',
    JSON.stringify({ message: {}, code: 42, traceId: [] })
  ],
  ['HTML success', 200, 'text/html', '<h1>SPA fallback</h1>'],
  ['null success', 200, 'application/json', 'null'],
  ['missing success data', 200, 'application/json', '{"code":"SUCCESS"}']
]) {
  test(`${label} produces a usable error without secondary parsing failures`, async ({ page }) => {
    await page.route('**/api/contract', (route) => route.fulfill({ status, contentType, body }))
    const result = await requestFailure(page)
    expect(result.failed).toBe(true)
    expect(result.status).toBe(status)
    expect(typeof result.message).toBe('string')
    expect(result.message.length).toBeGreaterThan(0)
    expect(result.traceId).toBeUndefined()
    expect(result.code).toBeUndefined()
  })
}

test('legacy HTTP messages remain readable without invented business metadata', async ({
  page
}) => {
  await page.route('**/api/contract', (route) =>
    route.fulfill({ status: 503, json: { message: '稍后重试' } })
  )
  expect(await requestFailure(page)).toEqual({
    failed: true,
    message: '稍后重试',
    status: 503,
    code: undefined,
    traceId: undefined
  })
})

test('forbidden requests are not refreshed or retried', async ({ page }) => {
  let calls = 0
  await page.route('**/api/contract', (route) => {
    calls++
    return route.fulfill({
      status: 403,
      json: { message: ' ', code: 'FORBIDDEN', traceId: 'denied' }
    })
  })
  expect(await requestFailure(page)).toEqual({
    failed: true,
    message: 'Request denied. Check your permissions or refresh and try again.',
    status: 403,
    code: 'FORBIDDEN',
    traceId: 'denied'
  })
  expect(calls).toBe(1)
})

test('network failures retain the transport fallback and have no HTTP status', async ({ page }) => {
  await page.route('**/api/contract', (route) => route.abort('failed'))
  expect(await requestFailure(page)).toEqual({
    failed: true,
    message: 'Service is temporarily unavailable. Please try again later.',
    status: undefined,
    code: undefined,
    traceId: undefined
  })
})

for (const clarifyTimeoutError of [false, true]) {
  test(`XHR timeout is normalized with clarifyTimeoutError=${clarifyTimeoutError}`, async ({
    page
  }) => {
    let release
    const held = new Promise((resolve) => {
      release = resolve
    })
    await page.route('**/api/contract', async (route) => {
      await held
      await route.fulfill({ json: { code: 'SUCCESS', data: null } })
    })
    try {
      expect(
        await requestFailure(page, {
          method: 'post',
          args: [
            endpoint,
            {},
            {
              timeout: 100,
              transitional: { clarifyTimeoutError }
            }
          ]
        })
      ).toEqual({
        failed: true,
        message: 'Request timed out. Please try again.',
        status: undefined,
        code: undefined,
        traceId: undefined
      })
    } finally {
      release()
    }
  })
}

test('login failures normalize only after the internal authentication channel', async ({
  page
}) => {
  await page.route('**/browser-auth/login', (route) =>
    route.fulfill({
      status: 401,
      json: { code: 'AUTH_401_001', message: '凭证错误', traceId: 'login-trace' }
    })
  )
  expect(await requestFailure(page, { method: 'login', args: ['user', 'wrong'] })).toEqual({
    failed: true,
    message: '凭证错误',
    status: 401,
    code: 'AUTH_401_001',
    traceId: 'login-trace'
  })
})

test('an unsuccessful retry preserves its error and cannot trigger a second refresh', async ({
  page
}) => {
  let reads = 0,
    refreshes = 0
  await page.route('**/api/contract', (route) => {
    reads++
    return route.fulfill({
      status: 401,
      json: { code: 'UNAUTHORIZED', message: '仍未授权', traceId: `attempt-${reads}` }
    })
  })
  await page.route('**/browser-auth/refresh', (route) => {
    refreshes++
    return route.fulfill({ json: { code: 'SUCCESS', data: null } })
  })
  expect(await requestFailure(page)).toEqual({
    failed: true,
    message: '仍未授权',
    status: 401,
    code: 'UNAUTHORIZED',
    traceId: 'attempt-2'
  })
  expect(reads).toBe(2)
  expect(refreshes).toBe(1)
})

test('the previous RequestError constructor and repeated reporting preserve identity', async ({
  page
}) => {
  expect(
    await page.evaluate(() => {
      const { api, reportFailure } = window.requestHarness
      const original = new api.RequestError('legacy', 418)
      try {
        reportFailure(original)
      } catch (error) {
        return {
          same: error === original,
          message: error.message,
          status: error.status,
          code: error.code,
          traceId: error.traceId
        }
      }
    })
  ).toEqual({ same: true, message: 'legacy', status: 418, code: undefined, traceId: undefined })
})

test('client fallback errors throw distinct RequestError subclasses and localize in zh-CN and en-US', async ({
  page
}) => {
  await page.route('**/api/contract-403', (route) =>
    route.fulfill({ status: 403, json: { message: ' ', code: 'FORBIDDEN' } })
  )
  await page.route('**/api/contract-html', (route) =>
    route.fulfill({ status: 200, contentType: 'text/html', body: '<h1>SPA fallback</h1>' })
  )
  await page.route('**/api/contract-biz-empty', (route) =>
    route.fulfill({ status: 200, json: { code: 'BIZ_ERR' } })
  )
  await page.route('**/api/contract-server', (route) =>
    route.fulfill({ status: 409, json: failure })
  )
  await page.route('**/api/contract-network', (route) => route.abort('failed'))

  const result = await page.evaluate(async () => {
    const {
      api,
      createAppI18n,
      formatErrorMessage,
      AccountChangedError,
      LoginExpiredError,
      AuthTimeoutError
    } = window.requestHarness
    const zhI18n = createAppI18n({ 'zh-CN': {}, 'en-US': {} }, () => 'zh-CN')
    const enI18n = createAppI18n({ 'zh-CN': {}, 'en-US': {} }, () => 'en-US')
    const zhT = (key) => zhI18n.global.t(key)
    const enT = (key) => enI18n.global.t(key)

    async function capture(url, ExpectedClass) {
      try {
        await api.get(url)
      } catch (error) {
        return {
          isRequestError: error instanceof api.RequestError,
          isExpected: error instanceof ExpectedClass,
          name: error.name,
          fromServer: error.fromServer,
          zh: formatErrorMessage(error, zhT),
          en: formatErrorMessage(error, enT)
        }
      }
    }

    return {
      forbidden: await capture('/api/contract-403', api.ForbiddenRequestError),
      invalidResponse: await capture('/api/contract-html', api.InvalidResponseError),
      requestFailed: await capture('/api/contract-biz-empty', api.RequestFailedError),
      serverMessage: await capture('/api/contract-server', api.ServiceUnavailableError),
      unavailable: await capture('/api/contract-network', api.ServiceUnavailableError),
      unauthorized: {
        isRequestError: new api.UnauthorizedRequestError() instanceof api.RequestError,
        zh: formatErrorMessage(new api.UnauthorizedRequestError(), zhT),
        en: formatErrorMessage(new api.UnauthorizedRequestError(), enT)
      },
      timeout: {
        isRequestError: new api.RequestTimeoutError() instanceof api.RequestError,
        zh: formatErrorMessage(new api.RequestTimeoutError(), zhT),
        en: formatErrorMessage(new api.RequestTimeoutError(), enT)
      },
      accountChanged: {
        zh: formatErrorMessage(new AccountChangedError(), zhT),
        en: formatErrorMessage(new AccountChangedError(), enT)
      },
      loginExpired: {
        zh: formatErrorMessage(new LoginExpiredError(), zhT),
        en: formatErrorMessage(new LoginExpiredError(), enT)
      },
      authTimeout: {
        zh: formatErrorMessage(new AuthTimeoutError(), zhT),
        en: formatErrorMessage(new AuthTimeoutError(), enT)
      },
      legacy: formatErrorMessage(new api.RequestError('legacy', 418), zhT),
      unknownFallback: formatErrorMessage('non-error', zhT, '自定义兜底')
    }
  })

  expect(result).toEqual({
    forbidden: {
      isRequestError: true,
      isExpected: true,
      name: 'ForbiddenRequestError',
      fromServer: false,
      zh: '无权限执行此操作，请检查权限或刷新后重试',
      en: 'Request denied. Check your permissions or refresh and try again.'
    },
    invalidResponse: {
      isRequestError: true,
      isExpected: true,
      name: 'InvalidResponseError',
      fromServer: false,
      zh: '服务响应格式异常，请稍后重试',
      en: 'Invalid server response format.'
    },
    requestFailed: {
      isRequestError: true,
      isExpected: true,
      name: 'RequestFailedError',
      fromServer: false,
      zh: '请求失败，请稍后重试',
      en: 'Request failed.'
    },
    serverMessage: {
      isRequestError: true,
      isExpected: true,
      name: 'ServiceUnavailableError',
      fromServer: true,
      zh: '账户名称已存在',
      en: '账户名称已存在'
    },
    unavailable: {
      isRequestError: true,
      isExpected: true,
      name: 'ServiceUnavailableError',
      fromServer: false,
      zh: '服务暂不可用，请稍后重试',
      en: 'Service is temporarily unavailable. Please try again later.'
    },
    unauthorized: {
      isRequestError: true,
      zh: '凭据无效或登录已过期，请重新登录',
      en: 'Invalid credentials or expired session. Please sign in again.'
    },
    timeout: {
      isRequestError: true,
      zh: '请求超时，请稍后重试',
      en: 'Request timed out. Please try again.'
    },
    accountChanged: {
      zh: '当前登录账号已变更，请重试',
      en: 'Signed-in account changed. Please try again.'
    },
    loginExpired: {
      zh: '登录已过期，请重新登录',
      en: 'Your session has expired. Please sign in again.'
    },
    authTimeout: {
      zh: '认证操作超时，请重试',
      en: 'Authentication operation timed out. Please try again.'
    },
    legacy: 'legacy',
    unknownFallback: '自定义兜底'
  })
})

test('auto CSRF mode caches disabled endpoints after the first probe and does not cache failures', async ({
  page
}) => {
  let csrfCalls = 0
  let failOnce = true
  await page.route('**/api/custom-csrf', (route) => {
    csrfCalls++
    if (failOnce) {
      failOnce = false
      return route.fulfill({ status: 503, json: { message: 'csrf unavailable' } })
    }
    return route.fulfill({ json: { enabled: false } })
  })
  await page.route('**/api/contract', (route) =>
    route.fulfill({ json: { code: 'SUCCESS', data: 'ok' } })
  )

  const result = await page.evaluate(async () => {
    const { createRequests } = window.requestHarness
    const req = createRequests({
      csrfPath: '/api/custom-csrf',
      csrfEnabled: 'auto',
      recoverSession: async () => {}
    })
    let firstFailed = false
    try {
      await req.post('/api/contract', {})
    } catch {
      firstFailed = true
    }
    const second = await req.post('/api/contract', {})
    const third = await req.post('/api/contract', {})
    return { firstFailed, second, third }
  })

  expect(result).toEqual({ firstFailed: true, second: 'ok', third: 'ok' })
  // 第 1 次 503 失败不缓存，第 2 次探测到 enabled=false 后缓存，第 3 次直接跳过。
  expect(csrfCalls).toBe(2)
})

test('explicit csrfEnabled=false skips all CSRF probes while csrfEnabled=true always fetches', async ({
  page
}) => {
  let disabledCsrfCalls = 0
  let forcedCsrfCalls = 0
  const seenHeaders = []
  await page.route('**/api/disabled-csrf', (route) => {
    disabledCsrfCalls++
    return route.fulfill({ status: 500, json: { message: 'should not be called' } })
  })
  await page.route('**/api/forced-csrf', (route) => {
    forcedCsrfCalls++
    if (forcedCsrfCalls === 1) {
      return route.fulfill({ json: { enabled: false } })
    }
    return route.fulfill({
      json: { enabled: true, headerName: 'X-XSRF-TOKEN', token: `tok-${forcedCsrfCalls}` }
    })
  })
  await page.route('**/api/contract', (route) => {
    seenHeaders.push(route.request().headers()['x-xsrf-token'] ?? null)
    return route.fulfill({ json: { code: 'SUCCESS', data: 'ok' } })
  })

  const result = await page.evaluate(async () => {
    const { createRequests } = window.requestHarness
    const offReq = createRequests({
      csrfPath: '/api/disabled-csrf',
      csrfEnabled: false,
      recoverSession: async () => {}
    })
    const onReq = createRequests({
      csrfPath: '/api/forced-csrf',
      csrfEnabled: true,
      recoverSession: async () => {}
    })
    return {
      off1: await offReq.post('/api/contract', {}),
      off2: await offReq.post('/api/contract', {}),
      on1: await onReq.post('/api/contract', {}),
      on2: await onReq.post('/api/contract', {})
    }
  })

  expect(result).toEqual({ off1: 'ok', off2: 'ok', on1: 'ok', on2: 'ok' })
  expect(disabledCsrfCalls).toBe(0)
  expect(forcedCsrfCalls).toBe(2)
  expect(seenHeaders).toEqual([null, null, null, 'tok-2'])
})
