import type { SystemDefinition } from '@baosys/common-ui/pages'

const MANAGER_UI_BASE_URL_STORAGE_KEY = 'baosys.managerUiBaseUrl'

const isSafeManagerUrl = (target: URL): boolean =>
  ['http:', 'https:'].includes(target.protocol) &&
  target.hostname === window.location.hostname &&
  target.protocol === window.location.protocol &&
  !target.username &&
  !target.password &&
  !target.search &&
  !target.hash &&
  target.pathname.endsWith('/')

const parseSafeManagerUrl = (raw?: string | null): URL | null => {
  if (!raw || !raw.trim()) return null
  try {
    const parsed = new URL(raw, window.location.origin)
    return isSafeManagerUrl(parsed) ? parsed : null
  } catch {
    return null
  }
}

const readStoredManagerUrl = (): URL | null => {
  try {
    return parseSafeManagerUrl(window.sessionStorage.getItem(MANAGER_UI_BASE_URL_STORAGE_KEY))
  } catch {
    return null
  }
}

/**
 * 为非 Manager 业务子系统创建统一的登录与退出导航器：
 * 自动解析并安全校验 Manager 基址，支持同源下转相对路径回跳。
 */
export function createSubsystemNavigation(explicitManagerBaseUrl?: string | null) {
  const explicit = parseSafeManagerUrl(explicitManagerBaseUrl)
  const fallback = new URL('/baosys-manager/', window.location.origin)
  let runtime: URL | null = explicit ?? readStoredManagerUrl()

  const getManagerUiBaseUrl = (): URL => explicit ?? runtime ?? fallback

  const syncManagerUiBaseUrl = (
    systems: ReadonlyArray<Pick<SystemDefinition, 'systemType' | 'uiBaseUrl'>>
  ): void => {
    if (explicit) return
    const manager = systems.find((item) => item.systemType === 'MGR')
    const parsed = parseSafeManagerUrl(manager?.uiBaseUrl)
    if (!parsed) return
    runtime = parsed
    try {
      window.sessionStorage.setItem(MANAGER_UI_BASE_URL_STORAGE_KEY, parsed.href)
    } catch {
      // 存储不可用时仍保留当前页面内存中的地址。
    }
  }

  const navigateToManager = (target: URL): void => {
    if (
      target.hostname !== window.location.hostname ||
      target.protocol !== window.location.protocol
    ) {
      throw new Error('Manager must use the same host and protocol as the subsystem')
    }
    window.location.assign(target.href)
  }

  const goToManagerSignOut = (): void => {
    navigateToManager(new URL('#/sign-out', getManagerUiBaseUrl()))
  }

  const goToManagerLogin = (returnUrl = window.location.href): void => {
    const managerBase = getManagerUiBaseUrl()
    const login = new URL('#/login', managerBase)
    let targetUrl = returnUrl
    // Nginx 同源入口下转为相对路径，兼容同一套服务通过内网 IP、公网 IP 或域名多入口访问。
    if (managerBase.origin === window.location.origin) {
      try {
        const parsed = new URL(returnUrl, window.location.origin)
        if (parsed.origin === window.location.origin) {
          targetUrl = `${parsed.pathname}${parsed.search}${parsed.hash}`
        }
      } catch {
        // 保留原始值交由后端白名单校验。
      }
    }
    login.hash = `/login?${new URLSearchParams({ redirect_url: targetUrl })}`
    navigateToManager(login)
  }

  return {
    getManagerUiBaseUrl,
    syncManagerUiBaseUrl,
    goToManagerSignOut,
    goToManagerLogin
  }
}
