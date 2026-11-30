/**
 * Manager 默认沿用当前 Origin 与 Vite base；其他子系统须显式配置 Manager UI 基址。
 */
export const managerUiBaseUrl = new URL(
  import.meta.env.VITE_MANAGER_UI_BASE_URL || import.meta.env.BASE_URL,
  window.location.origin
)
if (
  !['http:', 'https:'].includes(managerUiBaseUrl.protocol) ||
  managerUiBaseUrl.username ||
  managerUiBaseUrl.password ||
  managerUiBaseUrl.search ||
  managerUiBaseUrl.hash ||
  !managerUiBaseUrl.pathname.endsWith('/')
) {
  throw new Error('Invalid Manager UI base URL')
}
const navigateToManager = (target: URL, navigateWithinManager?: (path: string) => void): void => {
  if (
    target.hostname !== window.location.hostname ||
    target.protocol !== window.location.protocol
  ) {
    throw new Error('Manager must use the same host and protocol as the subsystem')
  }
  // Hash 导航不会重建模块；从当前页面判断重复跳转，不保留跨导航的状态。
  const sameApplication =
    window.location.origin === target.origin && window.location.pathname === target.pathname
  if (sameApplication && window.location.hash.split('?')[0] === target.hash.split('?')[0]) {
    return
  }
  if (sameApplication && navigateWithinManager) {
    navigateWithinManager(target.hash.slice(1))
  } else {
    window.location.assign(target.href)
  }
}

export const goToManagerSignOut = (): void => {
  navigateToManager(new URL('#/sign-out', managerUiBaseUrl))
}

export const goToManagerLogin = (
  returnUrl = window.location.href,
  navigateWithinManager?: (path: string) => void
): void => {
  const login = new URL('#/login', managerUiBaseUrl)
  const target = new URL(returnUrl, window.location.origin)
  // Manager 的站点根入口不属于子系统路径，登录后使用账户默认系统。
  const isRootEntry =
    target.origin === login.origin &&
    target.pathname === '/' &&
    (!target.hash || target.hash === '#/')
  if (!isRootEntry) {
    login.hash = `/login?${new URLSearchParams({ redirect_url: returnUrl })}`
  }
  navigateToManager(login, navigateWithinManager)
}
