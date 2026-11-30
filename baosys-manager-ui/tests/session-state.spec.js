import { test, expect } from '@playwright/test'

const prefix = '/api/baosys-manager/v1'
const permissions = ['MGR', 'MGR:user:list', 'MGR:user:add', 'MGR:user:session:list']
const user = (userId, displayName, grants = permissions) => ({
  userId,
  username: displayName,
  displayName,
  permissions: grants
})
const catalog = (label = '后台管理') => [
  {
    systemType: 'MGR',
    name: { 'zh-CN': label },
    uiBaseUrl: 'http://localhost:5178/baosys-manager/',
    homePath: '/users-management',
    permissions: []
  }
]
const success = (route, data) => route.fulfill({ json: { code: 'SUCCESS', data } })
const failure = (route, status, message) =>
  route.fulfill({ status, json: { code: 'TEST_ERROR', message } })
const deferred = () => {
  let resolve
  const promise = new Promise((done) => {
    resolve = done
  })
  return { promise, resolve }
}

async function setup(page) {
  const state = {
    user: user(1, 'account-A'),
    catalog: catalog(),
    meStatus: 200,
    catalogStatus: 200,
    refreshStatus: 401,
    calls: { me: 0, catalog: 0, refresh: 0, users: 0 }
  }
  await page.addInitScript(() => {
    localStorage.setItem('baosys-locale', 'zh-CN')
    window.documentMarker = crypto.randomUUID()
    // Dispatch visibility deliberately so OS focus changes cannot make these race tests flaky.
    Object.defineProperty(document, 'visibilityState', {
      get: () => window.testVisibility || 'hidden'
    })
  })
  await page.route('**/api/baosys-manager/**', (route) => {
    const path = new URL(route.request().url()).pathname
    if (path.endsWith('/csrf')) return route.fulfill({ json: { enabled: false } })
    if (path === `${prefix}/users/me`) {
      state.calls.me++
      return state.meStatus === 200
        ? success(route, state.user)
        : failure(route, state.meStatus, '身份服务暂不可用')
    }
    if (path === `${prefix}/systems`) {
      state.calls.catalog++
      return state.catalogStatus === 200
        ? success(route, state.catalog)
        : failure(route, state.catalogStatus, '目录服务暂不可用')
    }
    if (path === `${prefix}/browser-auth/refresh`) {
      state.calls.refresh++
      return state.refreshStatus === 200
        ? success(route, null)
        : failure(route, state.refreshStatus, '登录已失效')
    }
    if (path === `${prefix}/users`) {
      state.calls.users++
      return success(route, {
        items: [{ id: 5, name: state.user.username, permissions: ['MGR'], enabled: true }],
        total: 1
      })
    }
    return route.fulfill({ status: 404 })
  })
  return state
}

async function recheck(page) {
  await page.evaluate(() => {
    window.testVisibility = 'visible'
    document.dispatchEvent(new Event('visibilitychange'))
    window.testVisibility = 'hidden'
  })
}

async function snapshot(page) {
  return page.evaluate(async () => {
    const { useAuthStore } = await import('/baosys-manager/src/store/auth.ts')
    const auth = useAuthStore()
    return {
      user: auth.currentUser,
      systems: auth.systems,
      state: auth.state,
      authenticated: auth.isAuthenticated
    }
  })
}

for (const endpoint of ['identity', 'catalog']) {
  test(`initial ${endpoint} failure keeps the target route and offers a working retry`, async ({
    page
  }) => {
    const state = await setup(page)
    if (endpoint === 'identity') state.meStatus = 503
    else state.catalogStatus = 503
    await page.goto('/baosys-manager/#/users-management')
    await expect(page.getByRole('button', { name: '重试', exact: true })).toBeVisible()
    await expect(page).toHaveURL(/#\/users-management$/)
    expect((await snapshot(page)).user).toBeNull()
    expect(state.calls.users).toBe(0)
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
    state.meStatus = state.catalogStatus = 200
    await page.getByRole('button', { name: '重试', exact: true }).click()
    await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
    await expect(page.locator('.admin-header')).toContainText('account-A')
    expect(state.calls.me).toBe(2)
    expect(state.calls.users).toBe(1)
  })
}

for (const outcome of ['503', 'network', '403']) {
  test(`returning tab handles ${outcome} with a display-only snapshot and retry`, async ({
    page
  }) => {
    const state = await setup(page)
    await page.goto('/baosys-manager/#/users-management')
    await page.getByRole('button', { name: '新建', exact: true }).click()
    const before = await snapshot(page)
    const arrived = deferred(),
      release = deferred()
    await page.route(`**${prefix}/users/me`, async (route) => {
      arrived.resolve()
      await release.promise
      return outcome === 'network'
        ? route.abort('failed')
        : failure(route, Number(outcome), '复核暂不可用')
    })
    await recheck(page)
    await arrived.promise
    await recheck(page)
    await expect(page.getByText('正在确认登录状态')).toBeVisible()
    await expect(page.locator('.arco-drawer')).toHaveCount(0)
    await expect(page.getByRole('button', { name: '新建', exact: true })).toHaveCount(0)
    expect(await snapshot(page)).toMatchObject({
      user: before.user,
      systems: before.systems,
      state: 'checking',
      authenticated: false
    })
    release.resolve()
    await expect(page.getByRole('button', { name: '重试', exact: true })).toBeVisible()
    expect(await snapshot(page)).toMatchObject({
      user: before.user,
      systems: before.systems,
      state: 'error',
      authenticated: false
    })
    expect(state.calls.refresh).toBe(0)
    await expect(page).toHaveURL(/#\/users-management$/)
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
    await page.unroute(`**${prefix}/users/me`)
    await page.getByRole('button', { name: '重试', exact: true }).click()
    await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
    expect((await snapshot(page)).authenticated).toBe(true)
  })
}

for (const refreshStatus of [401, 200]) {
  test(`confirmed expiry redirects after one refresh (${refreshStatus})`, async ({ page }) => {
    const state = await setup(page)
    await page.goto('/baosys-manager/#/users-management')
    await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
    state.meStatus = 401
    state.refreshStatus = refreshStatus
    await recheck(page)
    await expect(page).toHaveURL(/#\/login\?/)
    await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
    expect(await snapshot(page)).toMatchObject({
      user: null,
      systems: [],
      state: 'expired',
      authenticated: false
    })
    expect(state.calls.refresh).toBe(1)
    expect(state.calls.me).toBe(refreshStatus === 200 ? 3 : 2)
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
  })
}

test('user and catalog are published together, including failed account rechecks', async ({
  page
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')
  await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
  state.user = user(2, 'account-B')
  state.catalog = catalog('新目录')
  state.catalogStatus = 503
  await recheck(page)
  await expect(page.getByText('目录服务暂不可用')).toBeVisible()
  expect(await snapshot(page)).toMatchObject({
    user: { userId: 1 },
    systems: catalog(),
    authenticated: false
  })
  state.catalogStatus = 200
  await page.getByRole('button', { name: '重试', exact: true }).click()
  await expect(page.locator('.admin-header')).toContainText('account-B')
  expect(await snapshot(page)).toMatchObject({
    user: state.user,
    systems: state.catalog,
    authenticated: true
  })
})

test('cross-port cookie change replaces identity without accepting the old list response', async ({
  page,
  context
}) => {
  await setup(page)
  await context.addCookies([
    { name: 'BAOSYS_ACCESS_TOKEN', value: 'A', domain: 'localhost', path: '/', httpOnly: true }
  ])
  const arrived = deferred(),
    release = deferred()
  await page.route(`**${prefix}/users/me`, (route) =>
    success(
      route,
      route.request().headers().cookie?.includes('BAOSYS_ACCESS_TOKEN=B')
        ? user(2, 'account-B')
        : user(1, 'account-A')
    )
  )
  await page.route(`**${prefix}/users?**`, async (route) => {
    const old = !route.request().headers().cookie?.includes('BAOSYS_ACCESS_TOKEN=B')
    if (old) {
      arrived.resolve()
      await release.promise
    }
    return success(route, {
      items: [
        { id: old ? 1 : 2, name: old ? 'old-account-row' : 'new-account-row', permissions: [] }
      ],
      total: 1
    })
  })
  await page.goto('/baosys-manager/#/users-management')
  await arrived.promise
  const marker = await page.evaluate(() => window.documentMarker)
  const other = await context.newPage()
  await other.route('http://localhost:5180/**', (route) =>
    route.fulfill({
      contentType: 'text/html',
      body: '<!doctype html><title>Other port</title>',
      headers: { 'set-cookie': 'BAOSYS_ACCESS_TOKEN=B; Path=/; HttpOnly; SameSite=Lax' }
    })
  )
  await other.goto('http://localhost:5180/')
  await other.evaluate(() => localStorage.setItem('other-port', 'private'))
  expect(await page.evaluate(() => localStorage.getItem('other-port'))).toBeNull()
  await recheck(page)
  await expect(page.locator('.admin-header')).toContainText('account-B')
  await expect(page.getByRole('button', { name: '详情: new-account-row' })).toBeVisible()
  const oldResponse = page.waitForResponse(
    (response) =>
      response.url().includes('/users?') &&
      response.request().headers().cookie?.includes('BAOSYS_ACCESS_TOKEN=A')
  )
  release.resolve()
  await (await oldResponse).finished()
  await expect(page.getByRole('button', { name: '详情: old-account-row' })).toHaveCount(0)
  await expect(page.locator('.arco-message-error')).toHaveCount(0)
  expect(await page.evaluate(() => window.documentMarker)).toBe(marker)
})

test('late catalog response cannot restore a session cleared by another tab', async ({
  page,
  context
}) => {
  await setup(page)
  await page.goto('/baosys-manager/#/users-management')
  await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
  const arrived = deferred(),
    release = deferred()
  await page.route(`**${prefix}/systems`, async (route) => {
    arrived.resolve()
    await release.promise
    return success(route, catalog('过期目录'))
  })
  await recheck(page)
  await arrived.promise
  const other = await context.newPage()
  await other.goto('/baosys-manager/tests/auth-harness.html')
  await other.route('**/csrf', (route) => route.fulfill({ json: { enabled: false } }))
  await other.route('**/browser-auth/logout', (route) => success(route, null))
  await other.evaluate(async () => {
    const api = await import('/baosys-manager/src/utils/request.ts')
    await api.logout()
  })
  await expect(page).toHaveURL(/#\/login\?/)
  const response = page.waitForResponse(`**${prefix}/systems`)
  release.resolve()
  await (await response).finished()
  expect(await snapshot(page)).toMatchObject({ user: null, systems: [], state: 'expired' })
  await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
})

test('rechecking permissions redirects before mounting a newly forbidden page', async ({
  page
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')
  await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
  state.user = user(1, 'account-A', [])
  await recheck(page)
  await expect(page).toHaveURL(/#\/authorized-systems$/)
  await expect(page.getByText('当前账户尚未分配子系统权限')).toBeVisible()
  expect(state.calls.users).toBe(1)
})

test('a newer same-origin login owns restoration even when the old catalog completes first', async ({
  page,
  context
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')
  await expect(page.getByRole('button', { name: '新建', exact: true })).toBeVisible()
  const oldArrived = deferred(),
    newArrived = deferred(),
    oldRelease = deferred(),
    newRelease = deferred()
  let requests = 0
  await page.route(`**${prefix}/systems`, async (route) => {
    const old = ++requests === 1
    const arrived = old ? oldArrived : newArrived
    arrived.resolve()
    await (old ? oldRelease : newRelease).promise
    return success(route, catalog(old ? '过期目录' : '当前目录'))
  })
  await recheck(page)
  await oldArrived.promise
  state.user = user(2, 'account-B')
  await page.evaluate(() => {
    window.testVisibility = 'visible'
  })
  const other = await context.newPage()
  await other.goto('/baosys-manager/tests/auth-harness.html')
  await other.route('**/csrf', (route) => route.fulfill({ json: { enabled: false } }))
  await other.route('**/browser-auth/login', (route) => success(route, { redirectUrl: '/' }))
  await other.evaluate(async () => {
    const api = await import('/baosys-manager/src/utils/request.ts')
    await api.login('account-B', 'test-password')
  })
  await newArrived.promise
  const oldResponse = page.waitForResponse(`**${prefix}/systems`)
  oldRelease.resolve()
  await (await oldResponse).finished()
  expect(await snapshot(page)).toMatchObject({ user: null, systems: [], state: 'checking' })
  newRelease.resolve()
  await expect(page.locator('.admin-header')).toContainText('account-B')
  expect(await snapshot(page)).toMatchObject({
    user: state.user,
    systems: catalog('当前目录'),
    state: 'ready'
  })
  expect(requests).toBe(2)
})

test('completion of an old save cannot show a toast or reload the new account page', async ({
  page
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')
  await page.getByRole('button', { name: '新建', exact: true }).click()
  const drawer = page.locator('.arco-drawer')
  await drawer.locator('input').first().fill('created-user')
  await drawer.locator('input[type=password]').fill('test-password')
  await drawer
    .locator('.arco-form-item')
    .filter({ hasText: '默认登录子系统' })
    .locator('.arco-select-view')
    .click()
  await page.getByText('后台管理 (MGR)', { exact: true }).click()
  const arrived = deferred(),
    release = deferred()
  await page.route(`**${prefix}/users`, async (route) => {
    if (route.request().method() !== 'POST') return route.fallback()
    arrived.resolve()
    await release.promise
    return success(route, { id: 8, name: 'created-user' })
  })
  await drawer.getByRole('button', { name: '保存', exact: true }).click()
  await arrived.promise
  state.user = user(2, 'account-B')
  await recheck(page)
  await expect(page.getByRole('button', { name: '详情: account-B' })).toBeVisible()
  const oldResponse = page.waitForResponse(
    (response) => response.url().endsWith('/users') && response.request().method() === 'POST'
  )
  release.resolve()
  await (await oldResponse).finished()
  await expect(page.locator('.arco-message')).toHaveCount(0)
  await expect(page.getByRole('button', { name: '详情: account-B' })).toBeVisible()
  expect(state.calls.users).toBe(2)
})
