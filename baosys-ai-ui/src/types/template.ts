import type {
  AiSlotWidgetType,
  AiWidgetOptionItem,
  AiWorkflowStepExecution
} from '@baosys/common-ui/ai'
import type { TargetAuthMode } from '@/types/targetService'

export type HttpMethodType = 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH'
export type CollectionStrategy = 'ONE_BY_ONE' | 'BATCH_MISSING' | 'AUTO_SMART'
export type RiskLevel = 'READ' | 'WRITE' | 'DANGEROUS'
export type ReplyMode = 'LLM_SUMMARY' | 'DIRECT_TEMPLATE'
export type SlotValueType =
  | 'STRING'
  | 'INTEGER'
  | 'NUMBER'
  | 'BOOLEAN'
  | 'ENUM'
  | 'STRING_ARRAY'
  | 'PASSWORD'

export type SlotWidgetType = AiSlotWidgetType
export type WidgetOptionItem = AiWidgetOptionItem
export type WorkflowStepExecution = AiWorkflowStepExecution

export interface WidgetRemoteSourceConfig {
  targetServiceId?: number | null
  path: string
  httpMethod?: HttpMethodType
  itemsPath?: string
  valueField: string
  labelField?: string
  descriptionField?: string
  childrenPath?: string
  childValueField?: string
  childLabelField?: string
  includeParentValue?: boolean
}

export interface SlotWidgetConfig {
  widgetType?: SlotWidgetType
  placeholder?: string
  helpText?: string
  options?: WidgetOptionItem[]
  remoteSource?: WidgetRemoteSourceConfig | null
  allowCustomInput?: boolean | null
  groupInMiniForm?: boolean | null
}

export interface WorkflowStepItem {
  stepKey: string
  name: string
  targetServiceId?: number | null
  httpMethod: HttpMethodType
  pathTemplate: string
  queryTemplate: Record<string, string>
  headersTemplate: Record<string, string>
  bodyTemplate?: string
  authMode?: TargetAuthMode | null
  responseExtractPath?: string
  outputMappings: Record<string, string>
  conditionSlotKey?: string
  conditionEquals?: string
  continueOnError: boolean
}

export interface TemplateSlotItem {
  id?: number
  slotKey: string
  label: string
  valueType: SlotValueType
  required: boolean
  askOrder: number
  extractHint: string
  promptQuestion: string
  validation: Record<string, unknown>
  defaultValue: unknown
  sensitive: boolean
  lookupConfig: Record<string, unknown> | null
  widgetConfig?: SlotWidgetConfig | null
}

export interface ErrorRecoveryRuleItem {
  httpStatus: number | null
  bizCode: string
  messageRegex: string
  targetSlotKey: string
  retryPrompt: string
}

export interface ApiTemplateSummary {
  id: number
  templateCode: string
  name: string
  targetSystemCode: string
  targetServiceId: number
  targetServiceName: string
  requiredPermission: string | null
  httpMethod: HttpMethodType
  pathTemplate: string
  authMode: TargetAuthMode
  collectionStrategy: CollectionStrategy
  riskLevel: RiskLevel
  confirmRequired: boolean
  replyMode: ReplyMode
  slotCount: number
  stepCount: number
  version: number
  enabled: boolean
  createdBy: number
  createdAt: string
  updatedAt: string
}

export interface ApiTemplateDetail {
  id: number
  templateCode: string
  name: string
  targetSystemCode: string
  targetServiceId: number
  targetServiceCode: string
  targetServiceName: string
  targetServiceBaseUrl: string
  intentDescription: string
  sampleUtterances: string[]
  requiredPermission: string | null
  httpMethod: HttpMethodType
  pathTemplate: string
  queryTemplate: Record<string, string>
  headersTemplate: Record<string, string>
  bodyTemplate: string | null
  authMode: TargetAuthMode
  collectionStrategy: CollectionStrategy
  riskLevel: RiskLevel
  confirmRequired: boolean
  confirmPromptTemplate: string | null
  errorRecoveryRules: ErrorRecoveryRuleItem[]
  responseExtractPath: string | null
  replyMode: ReplyMode
  answerPrompt: string | null
  directReplyTemplate: string | null
  llmModelId: number | null
  ttsModelId: number | null
  version: number
  enabled: boolean
  createdBy: number
  createdAt: string
  updatedAt: string
  slots: TemplateSlotItem[]
  workflowSteps: WorkflowStepItem[]
}

export interface SaveApiTemplatePayload {
  templateCode?: string
  name: string
  targetSystemCode: string
  targetServiceId: number
  intentDescription: string
  sampleUtterances: string[]
  requiredPermission?: string
  httpMethod: HttpMethodType
  pathTemplate: string
  queryTemplate: Record<string, string>
  headersTemplate: Record<string, string>
  bodyTemplate?: string
  authMode: TargetAuthMode
  collectionStrategy: CollectionStrategy
  riskLevel: RiskLevel
  confirmRequired: boolean
  confirmPromptTemplate?: string
  errorRecoveryRules: ErrorRecoveryRuleItem[]
  responseExtractPath?: string
  replyMode: ReplyMode
  answerPrompt?: string
  directReplyTemplate?: string
  llmModelId?: number | null
  ttsModelId?: number | null
  enabled: boolean
  slots: TemplateSlotItem[]
  workflowSteps?: WorkflowStepItem[]
}

export interface DryRunTemplatePayload {
  templateId?: number
  templateCode?: string
  slotValues: Record<string, unknown>
  executeHttp: boolean
}

export interface DryRunTemplateResult {
  templateCode: string
  resolvedMethod: HttpMethodType
  resolvedUrl: string
  maskedHeaders: Record<string, string>
  maskedBody: string | null
  missingRequiredSlots: string[]
  validationErrors: Record<string, string>
  executed: boolean
  httpStatus: number | null
  success: boolean
  extractedResponse: unknown
  rawResponsePreview: string | null
  errorMessage: string | null
  latencyMs: number
  auditId: number | null
  stepResults?: WorkflowStepExecution[]
}

export interface InvocationAudit {
  id: number
  traceId: string | null
  accountId: number
  conversationId: number | null
  templateId: number | null
  templateCode: string
  targetSystemCode: string
  httpMethod: string
  resolvedUrl: string
  maskedRequest: Record<string, unknown>
  httpStatus: number | null
  success: boolean
  errorCode: string | null
  errorMessage: string | null
  latencyMs: number
  llmModelUsed: string | null
  promptTokens: number | null
  completionTokens: number | null
  createdAt: string
}
