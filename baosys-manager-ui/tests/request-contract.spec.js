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
