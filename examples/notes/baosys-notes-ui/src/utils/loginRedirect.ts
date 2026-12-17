import { createSubsystemNavigation } from '@baosys/common-ui/navigation'

export const { getManagerUiBaseUrl, syncManagerUiBaseUrl, goToManagerSignOut, goToManagerLogin } =
  createSubsystemNavigation(import.meta.env.VITE_MANAGER_UI_BASE_URL)
