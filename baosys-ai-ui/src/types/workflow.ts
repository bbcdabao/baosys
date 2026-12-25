export type WorkflowExposureMode = 'AUTO' | 'TOOL' | 'SUBGRAPH'

export type WorkflowVersionStatus = 'PUBLISHED' | 'ARCHIVED'

export type WorkflowNodeType =
  | 'start'
  | 'llm'
  | 'knowledge_retrieval'
  | 'condition'
  | 'human_input'
  | 'http_api'
  | 'sub_workflow'
  | 'end'

export interface WorkflowNodePosition {
  x: number
  y: number
}

export interface WorkflowNode {
  id: string
  type: WorkflowNodeType
  label: string
  position?: WorkflowNodePosition
  config: Record<string, unknown>
}

export interface WorkflowEdge {
  id: string
  source: string
  target: string
  condition?: string
  label?: string
  isDefault?: boolean
}

export interface WorkflowDslSettings {
  recursionLimit?: number
  timeoutSeconds?: number
}

export interface WorkflowDsl {
  schemaVersion?: string
  settings?: WorkflowDslSettings
  nodes: WorkflowNode[]
  edges: WorkflowEdge[]
}

export interface WorkflowSummaryItem {
  id: number
  workflowCode: string
  name: string
  description: string
  targetSystemCode: string
  exposureMode: WorkflowExposureMode
  effectiveExposureMode: string
  sampleUtterances: string[]
  requiredPermission?: string | null
  publishedVersion?: number | null
  nodeCount: number
  enabled: boolean
  createdBy: number
  createdAt?: string
  updatedAt?: string
}

export interface WorkflowDetailItem {
  id: number
  workflowCode: string
  name: string
  description: string
  targetSystemCode: string
  exposureMode: WorkflowExposureMode
  effectiveExposureMode: string
  sampleUtterances: string[]
  requiredPermission?: string | null
  draftDsl: WorkflowDsl
  publishedVersion?: number | null
  enabled: boolean
  createdBy: number
  createdAt?: string
  updatedAt?: string
}

export interface WorkflowVersionItem {
  id: number
  workflowId: number
  version: number
  status: WorkflowVersionStatus
  dsl: WorkflowDsl
  changeSummary?: string
  publishedBy: number
  publishedAt?: string
}

export interface WorkflowValidationResult {
  valid: boolean
  effectiveExposureMode: string
  nodeCount: number
  edgeCount: number
  errors: string[]
  warnings: string[]
}

export interface WorkflowDryRunNodeTrace {
  nodeId: string
  nodeType: string
  label: string
  state: string
  latencyMs: number
  outputPreview?: Record<string, unknown>
  errorMessage?: string | null
}

export interface WorkflowDryRunResult {
  success: boolean
  engine: string
  dryRunId?: string | null
  interrupted: boolean
  replyText?: string | null
  interruptPayload?: Record<string, unknown> | null
  nodeTraces: WorkflowDryRunNodeTrace[]
  citations?: Array<{
    index?: number
    knowledgeBaseId?: number
    knowledgeBaseName?: string
    kbId?: number
    kbName?: string
    documentId: number
    documentTitle: string
    chunkIndex: number
    snippet: string
    score: number
  }>
  errorMessage?: string | null
  totalLatencyMs: number
}

export interface CreateWorkflowPayload {
  workflowCode: string
  name: string
  description?: string
  targetSystemCode?: string
  exposureMode?: WorkflowExposureMode
  sampleUtterances?: string[]
  requiredPermission?: string | null
  draftDsl?: WorkflowDsl
  enabled?: boolean
}

export interface UpdateWorkflowDraftPayload {
  name: string
  description?: string
  targetSystemCode?: string
  exposureMode?: WorkflowExposureMode
  sampleUtterances?: string[]
  requiredPermission?: string | null
  draftDsl?: WorkflowDsl
  enabled?: boolean
}

export interface DryRunWorkflowPayload {
  userQuery?: string
  inputs?: Record<string, unknown>
  draftDslOverride?: WorkflowDsl
  executeHttp?: boolean
  llmModelId?: number | null
  dryRunId?: string | null
  resumeAction?: 'USER_REPLY' | 'SECURE_SLOT' | 'WIDGET_INPUT' | 'CONFIRM' | 'CANCEL' | null
  resumeMessage?: string | null
  resumeSlotKey?: string | null
  resumeValues?: Record<string, unknown>
  resumeSensitiveValues?: Record<string, string>
}

export interface WorkflowRunSummaryItem {
  id: number
  runUuid: string
  workflowId?: number | null
  workflowCode: string
  workflowVersion: number
  accountId: number
  conversationId?: number | null
  traceId?: string | null
  dryRun: boolean
  status: string
  errorMessage?: string | null
  latencyMs: number
  startedAt?: string
  finishedAt?: string
}

export interface WorkflowNodeRunItem {
  id: number
  nodeId: string
  nodeType: string
  nodeLabel?: string | null
  status: string
  maskedOutput?: Record<string, unknown>
  errorMessage?: string | null
  latencyMs: number
  executedAt?: string
}

export interface WorkflowRunDetailItem extends WorkflowRunSummaryItem {
  maskedInput?: Record<string, unknown>
  maskedOutput?: Record<string, unknown>
  nodeRuns: WorkflowNodeRunItem[]
}
