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

const explicitManagerUiBaseUrl = parseSafeManagerUrl(import.meta.env.VITE_MANAGER_UI_BASE_URL)
const fallbackManagerUiBaseUrl = new URL('/baosys-manager/', window.location.origin)
let runtimeManagerUiBaseUrl: URL | null = explicitManagerUiBaseUrl ?? readStoredManagerUrl()

export const getManagerUiBaseUrl = (): URL =>
  explicitManagerUiBaseUrl ?? runtimeManagerUiBaseUrl ?? fallbackManagerUiBaseUrl

export const syncManagerUiBaseUrl = (
  systems: ReadonlyArray<Pick<SystemDefinition, 'systemType' | 'uiBaseUrl'>>
): void => {
  if (explicitManagerUiBaseUrl) return
  const manager = systems.find((item) => item.systemType === 'MGR')
  const parsed = parseSafeManagerUrl(manager?.uiBaseUrl)
  if (!parsed) return
  runtimeManagerUiBaseUrl = parsed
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

export const goToManagerSignOut = (): void => {
  navigateToManager(new URL('#/sign-out', getManagerUiBaseUrl()))
}

export const goToManagerLogin = (returnUrl = window.location.href): void => {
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
