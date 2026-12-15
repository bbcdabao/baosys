import type { SystemDefinition } from '@baosys/common-ui/pages'
import { MANAGER_API_PREFIX } from '@/constants/api'
import { get } from '@/utils/request'

export interface CurrentUser {
  id: number
  displayName: string
  permissions: string[]
  defaultSystemType: string
}

export const getCurrentUser = (): Promise<CurrentUser> => get(`${MANAGER_API_PREFIX}/users/me`)

export const getSystemCatalog = (): Promise<SystemDefinition[]> =>
  get(`${MANAGER_API_PREFIX}/systems`)
