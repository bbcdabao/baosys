import { AI_API_PREFIX } from '@/constants/api'
import type { PageResponse } from '@/types/model'
import type {
  ApiTemplateDetail,
  ApiTemplateSummary,
  DryRunTemplatePayload,
  DryRunTemplateResult,
  RiskLevel,
  SaveApiTemplatePayload
} from '@/types/template'
import { get, post, put, remove } from '@/utils/request'

export interface ListTemplatesParams {
  targetSystemCode?: string
  riskLevel?: RiskLevel
  enabled?: boolean
  keyword?: string
  page?: number
  size?: number
}

export const listTemplates = (
  params: ListTemplatesParams = {}
): Promise<PageResponse<ApiTemplateSummary>> =>
  get(`${AI_API_PREFIX}/templates`, {
    targetSystemCode: params.targetSystemCode || undefined,
    riskLevel: params.riskLevel || undefined,
    enabled: params.enabled,
    keyword: params.keyword || undefined,
    page: params.page ?? 0,
    size: params.size ?? 20
  })

export const getTemplate = (id: number): Promise<ApiTemplateDetail> =>
  get(`${AI_API_PREFIX}/templates/${id}`)

export const createTemplate = (payload: SaveApiTemplatePayload): Promise<ApiTemplateDetail> =>
  post(`${AI_API_PREFIX}/templates`, payload)

export const updateTemplate = (
  id: number,
  payload: SaveApiTemplatePayload
): Promise<ApiTemplateDetail> => put(`${AI_API_PREFIX}/templates/${id}`, payload)

export const deleteTemplate = (id: number): Promise<void> =>
  remove(`${AI_API_PREFIX}/templates/${id}`)

export const cloneTemplate = (id: number): Promise<ApiTemplateDetail> =>
  post(`${AI_API_PREFIX}/templates/${id}/clone`, {})

export const setTemplateEnabled = (id: number, enabled: boolean): Promise<ApiTemplateDetail> =>
  put(`${AI_API_PREFIX}/templates/${id}/enabled`, { enabled })

export const dryRunTemplate = (payload: DryRunTemplatePayload): Promise<DryRunTemplateResult> =>
  post(`${AI_API_PREFIX}/templates/dry-run`, payload, { timeout: 35_000 })
