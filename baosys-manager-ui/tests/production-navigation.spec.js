import { test, expect } from '@playwright/test'
import { resolve, sep } from 'node:path'
import { fileURLToPath } from 'node:url'
import { build } from 'vite'

const uiRoot = fileURLToPath(new URL('../', import.meta.url))
const outputRoot = resolve(uiRoot, '../.run/manager-navigation')
const base = '/baosys-manager/'
const prefix = '/api/baosys-manager/v1'
const origins = ['https://alpha.baosys.test', 'https://beta.baosys.test']
const explicitOrigin = 'https://alpha.baosys.test:8443'

test.beforeAll(async () => {
  test.setTimeout(60_000)
  const original = process.env.VITE_MANAGER_UI_BASE_URL
  try {
    for (const [variant, value] of [
      ['default', undefined],
      ['explicit', explicitOrigin + base]
    ]) {
      if (value === undefined) delete process.env.VITE_MANAGER_UI_BASE_URL
      else process.env.VITE_MANAGER_UI_BASE_URL = value
      // Only these generated directories are emptied; dist and runtime keys stay untouched.
      await build({
        root: uiRoot,
        mode: 'production',
        logLevel: 'error',
        build: { outDir: resolve(outputRoot, variant) }
      })
    }
  } finally {
    if (original === undefined) delete process.env.VITE_MANAGER_UI_BASE_URL
    else process.env.VITE_MANAGER_UI_BASE_URL = original
  }
})

async function setup(page, origin, permissions, variant = 'default') {
  const directory = resolve(outputRoot, variant)
  const state = { authenticated: false, logins: [], logouts: 0, refreshes: 0, unexpected: [] }
  await page.addInitScript(() => {
    localStorage.setItem('baosys-locale', 'zh-CN')
    window.navigationDocument = crypto.randomUUID()
  })
  // Serve the actual production bundle at browser-visible HTTPS origins. APIs remain test doubles.
  await page.route('**/*', async (route) => {
    const request = route.request()
    const url = new URL(request.url())
    if (![origin, explicitOrigin].includes(url.origin)) {
      state.unexpected.push(url.href)
      return route.abort()
    }
    const pathname = url.pathname
    if (pathname === '/api/baosys-manager/v1/browser-auth/csrf') {
      return route.fulfill({ json: { enabled: false } })
    }
    const success = (data) => route.fulfill({ json: { code: 'SUCCESS', data } })
    if (pathname === `${prefix}/browser-auth/login`) {
      const submitted = request.postDataJSON()
      state.logins.push(submitted)
      state.authenticated = true
      return success({
        redirectUrl: submitted.redirectUrl || `${url.origin}${base}#/authorized-systems`
      })
    }
    if (pathname === `${prefix}/browser-auth/logout`) {
      state.authenticated = false
      state.logouts++
      return success(null)
    }
    if (pathname === `${prefix}/browser-auth/refresh`) {
      state.refreshes++
      return route.fulfill({ status: 401, json: { message: 'Session expired' } })
    }
    if (pathname === `${prefix}/users/me`) {
      return state.authenticated
        ? success({ userId: 1, username: 'test', displayName: 'test', permissions })
        : route.fulfill({ status: 401, json: { message: 'Session expired' } })
    }
    if (pathname === `${prefix}/systems`) {
      return success([
        {
          systemType: 'MGR',
          name: { 'zh-CN': '后台管理', 'en-US': 'Management' },
          uiBaseUrl: origin + base,
          homePath: '/users-management',
          permissions: []
        }
      ])
    }
    if (pathname === `${prefix}/users`) {
      return success({ items: [], total: 0, page: 0, size: 20, totalPages: 0 })
    }
    if (pathname.startsWith(base)) {
      const file = resolve(
        directory,
        request.isNavigationRequest() ? 'index.html' : pathname.slice(base.length)
      )
      if (file.startsWith(directory + sep)) return route.fulfill({ path: file })
    }
    state.unexpected.push(url.href)
    return route.abort()
  })
  return state
}

async function login(page) {
  await page.locator('input[autocomplete=username]').fill('test')
  await page.locator('input[autocomplete=current-password]').fill('test-password-123')
  await page.getByRole('button', { name: '登录', exact: true }).click()
}

async function signOut(page, loginUrl) {
  // Two synchronous clicks must neither restart sign-out nor add a navigation loop.
  await page.getByRole('button', { name: '退出登录', exact: true }).evaluate((button) => {
    button.click()
    button.click()
  })
  await expect(page).toHaveURL(loginUrl)
  await expect(page.locator('input[autocomplete=username]')).toBeVisible()
}

for (const origin of origins) {
  test(`production bundle restores an expired Hash deep link and signs out on ${origin}`, async ({
    page
  }) => {
    const state = await setup(page, origin, ['MGR', 'MGR:user:list'])
    const nested = encodeURIComponent('/任务?state=open&next=/a#detail')
    const target = `${origin}${base}#/users-management?next=${nested}&page=2#details`
    await page.goto(target)
    await expect(page).toHaveURL(
      `${origin}${base}#/login?${new URLSearchParams({ redirect_url: target })}`
    )
    const document = await page.evaluate(() => window.navigationDocument)
    await login(page)
    await expect(page).toHaveURL(target)
    await expect(page.locator('.management-table')).toBeVisible()
    expect(state.logins[0].redirectUrl).toBe(target)
    await signOut(page, `${origin}${base}#/login`)
    expect(state.refreshes).toBe(1)
    expect(state.logouts).toBe(1)
    expect(await page.evaluate(() => window.navigationDocument)).toBe(document)
    expect(state.unexpected).toEqual([])
  })

  test(`production bundle supports two login/logout cycles without system access on ${origin}`, async ({
    page
  }) => {
    const state = await setup(page, origin, [])
    await page.goto(`${origin}${base}#/login`)
    const document = await page.evaluate(() => window.navigationDocument)
    for (let cycle = 1; cycle <= 2; cycle++) {
      await login(page)
      await expect(page).toHaveURL(`${origin}${base}#/authorized-systems`)
      await expect(page.getByText('当前账户尚未分配子系统权限')).toBeVisible()
      await signOut(page, `${origin}${base}#/login`)
      expect(state.logins).toHaveLength(cycle)
      expect(state.logouts).toBe(cycle)
      expect(await page.evaluate(() => window.navigationDocument)).toBe(document)
    }
    expect(state.unexpected).toEqual([])
  })
}

test('production build honors an explicit Manager origin for login and sign-out', async ({
  page
}) => {
  const origin = origins[0]
  const state = await setup(page, origin, ['MGR', 'MGR:user:list'], 'explicit')
  const target = `${origin}${base}#/users-management?task=123#details`
  await page.goto(target)
  await expect(page).toHaveURL(
    `${explicitOrigin}${base}#/login?${new URLSearchParams({ redirect_url: target })}`
  )
  await login(page)
  await expect(page).toHaveURL(target)
  await expect(page.locator('.management-table')).toBeVisible()
  await signOut(page, `${explicitOrigin}${base}#/login`)
  expect(state.logins[0].redirectUrl).toBe(target)
  expect(state.logouts).toBe(1)
  expect(state.unexpected).toEqual([])
})
