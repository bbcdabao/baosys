export type AiSlotValueType =
  | 'STRING'
  | 'INTEGER'
  | 'NUMBER'
  | 'BOOLEAN'
  | 'ENUM'
  | 'STRING_ARRAY'
  | 'PASSWORD'

export type AiSlotWidgetType =
  | 'AUTO'
  | 'TEXT'
  | 'PASSWORD'
  | 'NUMBER'
  | 'SWITCH'
  | 'RADIO'
  | 'SELECT'
  | 'MULTI_SELECT'
  | 'CHECKBOX_GROUP'
  | 'TREE_SELECT'
  | 'DATE'
  | 'DATE_TIME'

export type AiHttpMethodType = 'GET' | 'POST' | 'PUT' | 'DELETE' | 'PATCH'
export type AiRiskLevel = 'READ' | 'WRITE' | 'DANGEROUS'

export interface AiWidgetOptionItem {
  value: string
  label: string
  description?: string | null
  children?: AiWidgetOptionItem[] | null
}

export interface AiWorkflowWidgetField {
  slotKey: string
  label: string
  valueType: AiSlotValueType
  widgetType: AiSlotWidgetType
  required: boolean
  sensitive: boolean
  placeholder: string | null
  helpText: string | null
  defaultValue: unknown
  currentValue: unknown
  options: AiWidgetOptionItem[]
  validation: Record<string, unknown>
  allowCustomInput: boolean
  includeParentValue: boolean
}

export interface AiWorkflowActiveWidget {
  mode: 'SINGLE' | 'MINI_FORM' | string
  title: string
  description: string | null
  submitLabel: string | null
  fields: AiWorkflowWidgetField[]
}

export interface AiPendingConfirmation {
  templateCode: string
  templateName: string
  riskLevel: AiRiskLevel
  promptText: string
  maskedParams: Record<string, unknown>
  slotLabels?: Record<string, string>
  stepSummaries?: string[]
}

export interface AiWorkflowStepExecution {
  stepKey: string
  name: string
  httpMethod: AiHttpMethodType
  maskedUrl: string
  maskedBody: string | null
  executed: boolean
  skipped: boolean
  httpStatus: number | null
  success: boolean
  latencyMs: number
  errorMessage: string | null
  extractedData: unknown
  outputVariables: Record<string, unknown>
  auditId: number | null
}

export interface AiSubmitWidgetInputPayload {
  values: Record<string, unknown>
  sensitiveValues: Record<string, string>
}

export interface AiKnowledgeCitation {
  index: number
  knowledgeBaseId: number
  knowledgeBaseName: string
  documentId: number
  documentTitle: string
  chunkId: number
  chunkIndex: number
  sectionTitle: string | null
  snippet: string
  score: number
}
