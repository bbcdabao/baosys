export interface PageResponse<T> {
  items: T[]
  total: number
  page: number
  size: number
  totalPages: number
}

export type ModelType = 'LLM' | 'ASR' | 'TTS' | 'EMBEDDING' | 'RERANK'

export type ModelProtocol =
  | 'OPENAI_COMPATIBLE'
  | 'DASHSCOPE_CHAT_AUDIO'
  | 'DASHSCOPE_QWEN_TTS'
  | 'OPENAI_WHISPER'
  | 'OPENAI_AUDIO_SPEECH'
  | 'BROWSER_WEB_SPEECH'

export interface ModelProvider {
  id: number
  providerCode: string
  name: string
  modelType: ModelType
  protocol: ModelProtocol
  baseUrl: string
  modelName: string
  hasApiKey: boolean
  apiKeyMask: string | null
  capabilities: Record<string, unknown>
  defaultParams: Record<string, unknown>
  isDefault: boolean
  priority: number
  enabled: boolean
  createdBy: number
  createdAt: string
  updatedAt: string
}

export interface CreateModelProviderPayload {
  providerCode: string
  name: string
  modelType: ModelType
  protocol: ModelProtocol
  baseUrl: string
  modelName: string
  apiKey?: string
  capabilities?: Record<string, unknown>
  defaultParams?: Record<string, unknown>
  isDefault?: boolean
  priority?: number
  enabled?: boolean
}

export interface UpdateModelProviderPayload {
  name: string
  protocol: ModelProtocol
  baseUrl: string
  modelName: string
  apiKey?: string
  clearApiKey?: boolean
  capabilities?: Record<string, unknown>
  defaultParams?: Record<string, unknown>
  isDefault?: boolean
  priority?: number
  enabled?: boolean
}

export interface ModelTestResult {
  success: boolean
  latencyMs: number
  httpStatus: number | null
  replyPreview: string | null
  errorMessage: string | null
}
