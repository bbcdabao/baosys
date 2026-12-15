import { AI_API_PREFIX } from '@/constants/api'
import type { PageResponse } from '@/types/model'
import type { InvocationAudit } from '@/types/template'
import { get } from '@/utils/request'

export interface ListAuditsParams {
  templateCode?: string
  targetSystemCode?: string
  success?: boolean
  page?: number
  size?: number
}

export const listAudits = (params: ListAuditsParams = {}): Promise<PageResponse<InvocationAudit>> =>
  get(`${AI_API_PREFIX}/audits`, {
    templateCode: params.templateCode || undefined,
    targetSystemCode: params.targetSystemCode || undefined,
    success: params.success,
    page: params.page ?? 0,
    size: params.size ?? 20
  })

export const getAudit = (id: number): Promise<InvocationAudit> =>
  get(`${AI_API_PREFIX}/audits/${id}`)
