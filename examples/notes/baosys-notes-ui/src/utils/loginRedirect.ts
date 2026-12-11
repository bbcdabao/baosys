export const managerUiBaseUrl = new URL(
  import.meta.env.VITE_MANAGER_UI_BASE_URL || '/baosys-manager/',
  window.location.origin
)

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
  navigateToManager(new URL('#/sign-out', managerUiBaseUrl))
}

export const goToManagerLogin = (returnUrl = window.location.href): void => {
  const login = new URL('#/login', managerUiBaseUrl)
  login.hash = `/login?${new URLSearchParams({ redirect_url: returnUrl })}`
  navigateToManager(login)
}
