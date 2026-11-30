import { MANAGER_API_PREFIX } from '@/constants/api'
import type { SystemDefinition } from '@/types/system'
import { get } from '@/utils/request'

export const getSystemCatalog = (): Promise<SystemDefinition[]> =>
  get<SystemDefinition[]>(`${MANAGER_API_PREFIX}/v1/systems`)
