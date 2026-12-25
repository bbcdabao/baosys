import type {
  AiPendingConfirmation,
  AiSubmitWidgetInputPayload,
  AiWorkflowActiveWidget,
  AiWorkflowStepExecution
} from '@baosys/common-ui/ai'
import type { KnowledgeCitation } from '@/types/knowledge'
import type { SlotValueType } from '@/types/template'

export type WorkflowStatus =
  | 'IDLE'
  | 'SLOT_COLLECTING'
  | 'LOOKUP_DISAMBIGUATING'
  | 'WAITING_CONFIRM'
  | 'EXECUTING'
  | 'COMPLETED'
  | 'CANCELLED'

export type InputMode = 'TEXT' | 'VOICE'

export interface WorkflowSlotState {
  slotKey: string
  label: string
  valueType: SlotValueType
  required: boolean
  sensitive: boolean
  filled: boolean
  displayValue: string | null
  promptQuestion: string | null
}

export interface LookupCandidate {
  index: number
  label: string
  value: string
  resolvedSlots: Record<string, unknown>
}

export type PendingConfirmation = AiPendingConfirmation
export type WorkflowActiveWidget = AiWorkflowActiveWidget
export type WorkflowStepExecutionView = AiWorkflowStepExecution
export type SubmitWidgetInputPayload = AiSubmitWidgetInputPayload

export interface WorkflowStateView {
  status: WorkflowStatus
  templateCode: string | null
  templateName: string | null
  currentSlotKey: string | null
  currentSlotLabel: string | null
  currentSlotSensitive: boolean
  slots: WorkflowSlotState[]
  lookupCandidates: LookupCandidate[]
  pendingConfirmation: PendingConfirmation | null
  activeWidget: WorkflowActiveWidget | null
  stepNames: string[]
}

export interface ConversationSummary {
  sessionUuid: string
  sourceSystemCode: string
  title: string | null
  workflowStatus: WorkflowStatus
  createdAt: string
  updatedAt: string
}

export interface ChatMessageItem {
  id: number
  role: string
  inputMode: InputMode
  content: string
  metadata: Record<string, unknown>
  createdAt: string
  extractedData?: unknown
  auditId?: number | null
  executionHttpStatus?: number | null
  executionSuccess?: boolean | null
  stepResults?: WorkflowStepExecutionView[]
  citations?: KnowledgeCitation[]
}

export interface ConversationDetail {
  sessionUuid: string
  sourceSystemCode: string
  title: string | null
  workflow: WorkflowStateView
  messages: ChatMessageItem[]
}

export interface ChatTurnPayload {
  sessionUuid?: string
  sourceSystemCode?: string
  message: string
  inputMode?: InputMode
  llmModelId?: number
  voiceReply?: boolean
  pageContext?: Record<string, unknown>
}

export interface ChatTurnResponse {
  sessionUuid: string
  replyText: string
  workflow: WorkflowStateView
  executed: boolean
  executionSuccess: boolean | null
  executionHttpStatus: number | null
  extractedData: unknown
  auditId: number | null
  llmModelUsed: string | null
  stepResults?: WorkflowStepExecutionView[]
  citations?: KnowledgeCitation[]
}
