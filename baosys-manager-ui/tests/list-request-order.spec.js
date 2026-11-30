import { test, expect } from '@playwright/test'

const prefix = '/api/baosys-manager/v1'
const deferred = () => {
  let resolve
  const promise = new Promise((done) => {
    resolve = done
  })
  return { promise, resolve }
}
const success = (route, data) => route.fulfill({ json: { code: 'SUCCESS', data } })

for (const kind of ['users', 'sessions']) {
  const routeName = kind === 'users' ? 'users-management' : 'login-sessions'
  const endpoint = `${prefix}/${kind === 'users' ? 'users' : 'login-sessions'}`
  const queryKey = kind === 'users' ? 'name' : 'userName'
  const record = (name) =>
    kind === 'users'
      ? { id: 2, name, permissions: [], enabled: true }
      : {
          id: 2,
          userId: 2,
          userName: name,
          permissions: [],
          loginAt: '2026-11-29T08:00:00Z',
          expiresAt: '2026-12-01T08:00:00Z'
        }
  const result = (route, name) => success(route, { items: [record(name)], total: 1 })

  async function setup(page) {
    await page.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'))
    await page.route('**/api/baosys-manager/**', (route) => {
      const path = new URL(route.request().url()).pathname
      if (path === `${prefix}/users/me`)
        return success(route, {
          userId: 1,
          displayName: 'test',
          permissions: ['MGR', 'MGR:user:list', 'MGR:user:session:list']
        })
      if (path === `${prefix}/systems`) return success(route, [])
      if (path === endpoint) return result(route, 'initial-row')
      return route.fulfill({ status: 404 })
    })
    await page.goto(`/baosys-manager/#/${routeName}`)
    await expect(page.getByRole('button', { name: '详情: initial-row' })).toBeVisible()
  }

  async function search(page, name) {
    const input = page.locator('.filter-form input').first()
    await input.fill(name)
    await input.press('Enter')
  }

  test(`${kind}: slow A cannot overwrite completed B`, async ({ page }) => {
    await setup(page)
    const arrived = deferred(),
      release = deferred()
    await page.route(`**${endpoint}?**`, async (route) => {
      const query = new URL(route.request().url()).searchParams.get(queryKey)
      if (query === 'A') {
        arrived.resolve()
        await release.promise
      }
      return result(route, `${query}-row`)
    })
    await search(page, 'A')
    await arrived.promise
    await search(page, 'B')
    await expect(page.getByRole('button', { name: '详情: B-row' })).toBeVisible()
    const response = page.waitForResponse(
      (res) => new URL(res.url()).searchParams.get(queryKey) === 'A'
    )
    release.resolve()
    await (await response).finished()
    await expect(page.getByRole('button', { name: '详情: B-row' })).toBeVisible()
    await expect(page.getByRole('button', { name: '详情: A-row' })).toHaveCount(0)
  })

  test(`${kind}: stale failure cannot stop the latest loading state`, async ({ page }) => {
    await setup(page)
    const a = deferred(),
      b = deferred(),
      arrivedA = deferred(),
      arrivedB = deferred()
    await page.route(`**${endpoint}?**`, async (route) => {
      const query = new URL(route.request().url()).searchParams.get(queryKey)
      if (query === 'A') {
        arrivedA.resolve()
        await a.promise
        return route.fulfill({ status: 503, json: { message: 'stale failure' } })
      }
      arrivedB.resolve()
      await b.promise
      return result(route, 'B-row')
    })
    await search(page, 'A')
    await arrivedA.promise
    await search(page, 'B')
    await arrivedB.promise
    const response = page.waitForResponse(
      (res) => new URL(res.url()).searchParams.get(queryKey) === 'A'
    )
    a.resolve()
    await (await response).finished()
    await expect(page.getByRole('button', { name: '查询', exact: true })).toHaveClass(
      /arco-btn-loading/
    )
    await expect(page.getByText('stale failure')).toHaveCount(0)
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
    b.resolve()
    await expect(page.getByRole('button', { name: '详情: B-row' })).toBeVisible()
    await expect(page.getByRole('button', { name: '查询', exact: true })).not.toHaveClass(
      /arco-btn-loading/
    )
  })

  test(`${kind}: latest failure survives old success and retries the current filter`, async ({
    page
  }) => {
    await setup(page)
    const arrived = deferred(),
      release = deferred()
    let retry = false
    await page.route(`**${endpoint}?**`, async (route) => {
      const query = new URL(route.request().url()).searchParams.get(queryKey)
      if (query === 'A') {
        arrived.resolve()
        await release.promise
        return result(route, 'A-row')
      }
      expect(query).toBe('B')
      return retry
        ? result(route, 'B-row')
        : route.fulfill({ status: 503, json: { message: 'latest failure' } })
    })
    await search(page, 'A')
    await arrived.promise
    await search(page, 'B')
    await expect(page.getByText('latest failure')).toBeVisible()
    const response = page.waitForResponse(
      (res) => new URL(res.url()).searchParams.get(queryKey) === 'A'
    )
    release.resolve()
    await (await response).finished()
    await expect(page.getByText('latest failure')).toBeVisible()
    await expect(page.getByRole('button', { name: '详情: A-row' })).toHaveCount(0)
    retry = true
    await page.getByRole('button', { name: '重试', exact: true }).click()
    await expect(page.getByRole('button', { name: '详情: B-row' })).toBeVisible()
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
  })

  test(`${kind}: disposed request cannot affect a newly mounted page`, async ({ page }) => {
    await setup(page)
    const arrived = deferred(),
      release = deferred()
    await page.route(`**${endpoint}?**`, async (route) => {
      const query = new URL(route.request().url()).searchParams.get(queryKey)
      if (query === 'A') {
        arrived.resolve()
        await release.promise
        return route.fulfill({ status: 503, json: { message: 'disposed failure' } })
      }
      return result(route, 'fresh-row')
    })
    await search(page, 'A')
    await arrived.promise
    await page.evaluate(() => {
      window.location.hash = '#/authorized-systems'
    })
    await expect(page).toHaveURL(/#\/authorized-systems$/)
    await expect(page.locator('.filter-form')).toHaveCount(0)
    await page.evaluate((path) => {
      window.location.hash = `#/${path}`
    }, routeName)
    await expect(page.getByRole('button', { name: '详情: fresh-row' })).toBeVisible()
    const response = page.waitForResponse(
      (res) => new URL(res.url()).searchParams.get(queryKey) === 'A'
    )
    release.resolve()
    await (await response).finished()
    await expect(page.getByRole('button', { name: '详情: fresh-row' })).toBeVisible()
    await expect(page.getByText('disposed failure')).toHaveCount(0)
    await expect(page.locator('.arco-message-error')).toHaveCount(0)
  })
}
