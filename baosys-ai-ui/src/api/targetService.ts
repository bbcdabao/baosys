import { AI_API_PREFIX } from '@/constants/api'
import type { PageResponse } from '@/types/model'
import type {
  CreateTargetServicePayload,
  DiscoveredServicesResponse,
  TargetService,
  TargetServiceTestResult,
  UpdateTargetServicePayload
} from '@/types/targetService'
import { get, post, put, remove } from '@/utils/request'

export interface ListTargetServicesParams {
  systemCode?: string
  keyword?: string
  enabled?: boolean
  page?: number
  size?: number
}

export const listTargetServices = (
  params: ListTargetServicesParams = {}
): Promise<PageResponse<TargetService>> =>
  get(`${AI_API_PREFIX}/target-services`, {
    systemCode: params.systemCode || undefined,
    keyword: params.keyword || undefined,
    enabled: params.enabled,
    page: params.page ?? 0,
    size: params.size ?? 20
  })

export const listDiscoveredServices = (): Promise<DiscoveredServicesResponse> =>
  get(`${AI_API_PREFIX}/target-services/discovered-services`)

export const createTargetService = (payload: CreateTargetServicePayload): Promise<TargetService> =>
  post(`${AI_API_PREFIX}/target-services`, payload)

export const updateTargetService = (
  id: number,
  payload: UpdateTargetServicePayload
): Promise<TargetService> => put(`${AI_API_PREFIX}/target-services/${id}`, payload)

export const setTargetServiceEnabled = (id: number, enabled: boolean): Promise<TargetService> =>
  put(`${AI_API_PREFIX}/target-services/${id}/enabled`, { enabled })

export const testTargetService = (id: number): Promise<TargetServiceTestResult> =>
  post(`${AI_API_PREFIX}/target-services/${id}/test`, {})

export const deleteTargetService = (id: number): Promise<void> =>
  remove(`${AI_API_PREFIX}/target-services/${id}`)
