import { test, expect } from '@playwright/test'

const prefix = '/api/baosys-manager/v1'
const systems = [
  {
    systemType: 'MGR',
    name: { 'zh-CN': '后台管理', 'en-US': 'Management' },
    uiBaseUrl: 'http://localhost:5178/baosys-manager/',
    homePath: '/users-management',
    permissions: [
      { code: 'MGR:user:list', name: { 'zh-CN': '查看用户', 'en-US': 'View users' } },
      { code: 'MGR:user:add', name: { 'zh-CN': '新增用户', 'en-US': 'Create users' } },
      { code: 'MGR:user:update', name: { 'zh-CN': '修改用户', 'en-US': 'Update users' } },
      { code: 'MGR:user:session:list', name: { 'zh-CN': '查看登录会话', 'en-US': 'View sessions' } }
    ]
  },
  {
    systemType: 'CRM2',
    name: { 'zh-CN': '客户关系二期', 'en-US': 'CRM Phase 2' },
    uiBaseUrl: 'http://localhost:8082/baosys-crm2/',
    homePath: '/',
    permissions: [
      { code: 'CRM2:customer:list', name: { 'zh-CN': '查看客户', 'en-US': 'View customers' } },
      {
        code: 'CRM2:customer:detail:export',
        name: { 'zh-CN': '导出客户明细', 'en-US': 'Export customer details' }
      }
    ]
  }
]

async function setup(page) {
  const state = { creates: [], updates: [] }
  let storedUser = {
    id: 2,
    name: 'crm2-operator',
    permissions: [
      'MGR',
      'MGR:user:list',
      'MGR:user:session:list',
      'CRM2',
      'CRM2:customer:list',
      'CRM2:customer:detail:export'
    ],
    defaultSystemType: 'CRM2',
    enabled: true,
    status: true
  }

  await page.addInitScript(() => localStorage.setItem('baosys-locale', 'zh-CN'))
  await page.route('**/csrf', (route) =>
    route.fulfill({ json: { headerName: 'X-CSRF', token: 'test' } })
  )
  await page.route('**/api/baosys-manager/**', (route) => {
    const req = route.request()
    const path = new URL(req.url()).pathname
    if (path.endsWith('/csrf')) return route.fallback()
    if (path === `${prefix}/users/me`) {
      return route.fulfill({
        json: {
          code: 'SUCCESS',
          data: {
            userId: 1,
            username: 'admin',
            displayName: 'admin',
            permissions: [
              'MGR',
              'MGR:user:list',
              'MGR:user:add',
              'MGR:user:update',
              'MGR:user:session:list'
            ]
          }
        }
      })
    }
    if (path === `${prefix}/systems`) {
      return route.fulfill({ json: { code: 'SUCCESS', data: systems } })
    }
    if (path === `${prefix}/users` && req.method() === 'GET') {
      return route.fulfill({
        json: {
          code: 'SUCCESS',
          data: { items: [storedUser], total: 1, page: 0, size: 20, totalPages: 1 }
        }
      })
    }
    if (path === `${prefix}/users` && req.method() === 'POST') {
      const payload = req.postDataJSON()
      state.creates.push(payload)
      return route.fulfill({
        json: { code: 'SUCCESS', data: { id: 3, ...payload, status: false } }
      })
    }
    if (path === `${prefix}/users` && req.method() === 'PUT') {
      const payload = req.postDataJSON()
      state.updates.push(payload)
      storedUser = { ...storedUser, ...payload }
      return route.fulfill({ json: { code: 'SUCCESS', data: storedUser } })
    }
    if (path === `${prefix}/login-sessions` && req.method() === 'GET') {
      return route.fulfill({
        json: {
          code: 'SUCCESS',
          data: {
            items: [
              {
                id: 99,
                userId: 2,
                userName: 'crm2-operator',
                permissions: storedUser.permissions,
                loginClient: 'Browser',
                loginAt: '2026-12-01T00:00:00Z',
                expiresAt: '2026-12-02T00:00:00Z'
              }
            ],
            total: 1,
            page: 0,
            size: 20,
            totalPages: 1
          }
        }
      })
    }
    return route.fulfill({ status: 404 })
  })
  return state
}

test('CRM2 catalog entries and multi-segment permissions survive edit and save without retirement warnings', async ({
  page
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')

  const row = page.locator('.arco-table-tr', { hasText: 'crm2-operator' })
  await expect(row).toContainText('客户关系二期')
  await expect(row).toContainText('后台管理')

  await row.getByRole('button', { name: '详情: crm2-operator' }).click()
  const details = page.locator('.arco-drawer', { hasText: '用户详情' })
  await expect(details).toContainText('客户关系二期')
  await expect(details).toContainText('导出客户明细')
  await expect(details).toContainText('查看登录会话')

  await details.getByRole('button', { name: '编辑' }).click()
  const editor = page.locator('.arco-drawer', { hasText: '编辑用户' })
  await expect(editor).toBeVisible()
  await expect(editor.getByPlaceholder('请输入用户名称')).toBeDisabled()
  await expect(editor.getByPlaceholder('请输入用户名称')).toHaveValue('crm2-operator')
  await expect(page.locator('.arco-message-warning')).toHaveCount(0)
  await expect(editor.getByLabel('查看客户')).toBeChecked()
  await expect(editor.getByLabel('导出客户明细')).toBeChecked()
  await expect(editor.getByLabel('查看登录会话')).toBeChecked()

  await editor.getByRole('button', { name: '保存' }).click()
  await expect.poll(() => state.updates.length).toBe(1)
  expect(state.updates[0]).not.toHaveProperty('name')
  expect([...state.updates[0].permissions].sort()).toEqual([
    'CRM2',
    'CRM2:customer:detail:export',
    'CRM2:customer:list',
    'MGR',
    'MGR:user:list',
    'MGR:user:session:list'
  ])

  await page.goto('/baosys-manager/#/login-sessions')
  await page.getByRole('button', { name: '详情: crm2-operator' }).click()
  await expect(page.locator('.arco-drawer', { hasText: '登录详情' })).toContainText('客户关系二期')
})

test('user create and edit enforce 72 UTF-8 byte password limit without truncating input', async ({
  page
}) => {
  const state = await setup(page)
  await page.goto('/baosys-manager/#/users-management')

  await page.getByRole('button', { name: '新建' }).click()
  const drawer = page.locator('.arco-drawer', { hasText: '新建用户' })
  await drawer.getByPlaceholder('请输入用户名称').fill('pw-tester')
  await drawer.locator('.arco-select-view').nth(1).click()
  await page.getByText('客户关系二期 (CRM2)', { exact: true }).click()

  const passInput = drawer.locator('input[type=password]')
  const ascii73 = 'a'.repeat(73)
  await passInput.fill(ascii73)
  expect(await passInput.inputValue()).toBe(ascii73)
  await drawer.getByRole('button', { name: '保存' }).click()
  await expect(drawer).toContainText('密码不能超过 72 个 UTF-8 字节')
  expect(state.creates).toHaveLength(0)

  const multi75 = '密'.repeat(25)
  await passInput.fill(multi75)
  expect(await passInput.inputValue()).toBe(multi75)
  await drawer.getByRole('button', { name: '保存' }).click()
  await expect(drawer).toContainText('密码不能超过 72 个 UTF-8 字节')
  expect(state.creates).toHaveLength(0)

  const multi72 = '密'.repeat(24)
  await passInput.fill(multi72)
  await drawer.getByRole('button', { name: '保存' }).click()
  await expect.poll(() => state.creates.length).toBe(1)
  expect(state.creates[0].pass).toBe(multi72)

  await page.getByRole('button', { name: '详情: crm2-operator' }).click()
  await page
    .locator('.arco-drawer', { hasText: '用户详情' })
    .getByRole('button', { name: '编辑' })
    .click()
  const editDrawer = page.locator('.arco-drawer', { hasText: '编辑用户' })
  const editPass = editDrawer.locator('input[type=password]')
  await editPass.fill(multi75)
  await editDrawer.getByRole('button', { name: '保存' }).click()
  await expect(editDrawer).toContainText('密码不能超过 72 个 UTF-8 字节')
  expect(state.updates).toHaveLength(0)

  const ascii72 = 'a'.repeat(72)
  await editPass.fill(ascii72)
  await editDrawer.getByRole('button', { name: '保存' }).click()
  await expect.poll(() => state.updates.length).toBe(1)
  expect(state.updates[0].pass).toBe(ascii72)
})
