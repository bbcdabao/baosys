import { AI_API_PREFIX } from '@/constants/api'
import type {
  CreateModelProviderPayload,
  ModelProvider,
  ModelTestResult,
  ModelType,
  PageResponse,
  UpdateModelProviderPayload
} from '@/types/model'
import { get, post, put, remove } from '@/utils/request'

export interface ListModelsParams {
  modelType?: ModelType
  keyword?: string
  enabled?: boolean
  page?: number
  size?: number
}

export const listModels = (params: ListModelsParams = {}): Promise<PageResponse<ModelProvider>> =>
  get(`${AI_API_PREFIX}/models`, {
    modelType: params.modelType,
    keyword: params.keyword || undefined,
    enabled: params.enabled,
    page: params.page ?? 0,
    size: params.size ?? 20
  })

export const createModel = (payload: CreateModelProviderPayload): Promise<ModelProvider> =>
  post(`${AI_API_PREFIX}/models`, payload)

export const updateModel = (
  id: number,
  payload: UpdateModelProviderPayload
): Promise<ModelProvider> => put(`${AI_API_PREFIX}/models/${id}`, payload)

export const deleteModel = (id: number): Promise<void> => remove(`${AI_API_PREFIX}/models/${id}`)

export const setDefaultModel = (id: number): Promise<ModelProvider> =>
  put(`${AI_API_PREFIX}/models/${id}/default`, {})

export const testModelConnection = (id: number): Promise<ModelTestResult> =>
  post(`${AI_API_PREFIX}/models/${id}/test`, {}, { timeout: 35_000 })
