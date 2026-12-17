import { AI_API_PREFIX } from '@/constants/api'
import type {
  ChatTurnPayload,
  ChatTurnResponse,
  ConversationDetail,
  ConversationSummary,
  SubmitWidgetInputPayload
} from '@/types/chat'
import { get, post, remove } from '@/utils/request'

export const listChatSessions = (limit = 30): Promise<ConversationSummary[]> =>
  get(`${AI_API_PREFIX}/chat/sessions`, { limit })

export const getChatSession = (sessionUuid: string): Promise<ConversationDetail> =>
  get(`${AI_API_PREFIX}/chat/sessions/${encodeURIComponent(sessionUuid)}`)

export const deleteChatSession = (sessionUuid: string): Promise<void> =>
  remove(`${AI_API_PREFIX}/chat/sessions/${encodeURIComponent(sessionUuid)}`)

export const sendChatTurn = (payload: ChatTurnPayload): Promise<ChatTurnResponse> =>
  post(`${AI_API_PREFIX}/chat/turns`, payload, { timeout: 60_000 })

export const submitSecureSlot = (
  sessionUuid: string,
  slotKey: string,
  value: string
): Promise<ChatTurnResponse> =>
  post(
    `${AI_API_PREFIX}/chat/turns/${encodeURIComponent(sessionUuid)}/secure-slot`,
    { slotKey, value },
    { timeout: 60_000 }
  )

export const submitWidgetInput = (
  sessionUuid: string,
  payload: SubmitWidgetInputPayload
): Promise<ChatTurnResponse> =>
  post(`${AI_API_PREFIX}/chat/turns/${encodeURIComponent(sessionUuid)}/widget-input`, payload, {
    timeout: 60_000
  })

export const reopenSlotForEdit = (
  sessionUuid: string,
  slotKey: string
): Promise<ChatTurnResponse> =>
  post(
    `${AI_API_PREFIX}/chat/turns/${encodeURIComponent(sessionUuid)}/edit-slot/${encodeURIComponent(slotKey)}`,
    {},
    { timeout: 15_000 }
  )

export const confirmWorkflowExecution = (sessionUuid: string): Promise<ChatTurnResponse> =>
  post(
    `${AI_API_PREFIX}/chat/turns/${encodeURIComponent(sessionUuid)}/confirm`,
    {},
    { timeout: 60_000 }
  )

export const cancelWorkflow = (sessionUuid: string): Promise<ChatTurnResponse> =>
  post(
    `${AI_API_PREFIX}/chat/turns/${encodeURIComponent(sessionUuid)}/cancel`,
    {},
    { timeout: 15_000 }
  )
