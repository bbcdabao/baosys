import { AI_API_PREFIX, BROWSER_AUTH_PREFIX } from '@/constants/api'
import type {
  ChatTurnPayload,
  ChatTurnResponse,
  ConversationDetail,
  ConversationSummary,
  SubmitWidgetInputPayload
} from '@/types/chat'
import type { KnowledgeCitation } from '@/types/knowledge'
import { get, post, remove, RequestError, UnauthorizedRequestError } from '@/utils/request'

export interface ChatStreamNodeEvent {
  nodeId: string
  label: string
  state: string
  route?: string | null
  latencyMs?: number
}

export interface ChatStreamCallbacks {
  onStatus?: (stage: string) => void
  onNodeEvent?: (event: ChatStreamNodeEvent) => void
  onCitations?: (citations: KnowledgeCitation[]) => void
  onDelta?: (text: string) => void
  onDone?: (response: ChatTurnResponse) => void
  signal?: AbortSignal
}

type CsrfPayload = { enabled?: boolean; headerName?: string; token?: string }

let csrfDisabledCache = false

const resolveCsrfHeader = async (): Promise<Record<string, string>> => {
  const envFlag = String(import.meta.env.VITE_CSRF_ENABLED ?? '').toLowerCase()
  if (envFlag === 'false' || envFlag === '0' || envFlag === 'off' || csrfDisabledCache) {
    return {}
  }
  try {
    const data = await get<CsrfPayload>(`${BROWSER_AUTH_PREFIX}/csrf`)
    if (data && data.enabled === false) {
      csrfDisabledCache = true
      return {}
    }
    if (data?.headerName && data?.token) {
      return { [data.headerName]: data.token }
    }
  } catch {
    // Non-fatal: let the streaming POST proceed and surface server status if CSRF is required.
  }
  return {}
}

export const listChatSessions = (limit = 30): Promise<ConversationSummary[]> =>
  get(`${AI_API_PREFIX}/chat/sessions`, { limit })

export const getChatSession = (sessionUuid: string): Promise<ConversationDetail> =>
  get(`${AI_API_PREFIX}/chat/sessions/${encodeURIComponent(sessionUuid)}`)

export const deleteChatSession = (sessionUuid: string): Promise<void> =>
  remove(`${AI_API_PREFIX}/chat/sessions/${encodeURIComponent(sessionUuid)}`)

export const sendChatTurn = (payload: ChatTurnPayload): Promise<ChatTurnResponse> =>
  post(`${AI_API_PREFIX}/chat/turns`, payload, { timeout: 60_000 })

/**
 * 发起真流式 SSE 对话请求，实时回调阶段状态、LangGraph 节点进度与增量 Token，
 * 并在流结束时返回完整 {@link ChatTurnResponse}。
 */
export const streamChatTurn = async (
  payload: ChatTurnPayload,
  callbacks: ChatStreamCallbacks = {}
): Promise<ChatTurnResponse> => {
  const csrfHeaders = await resolveCsrfHeader()
  const response = await fetch(`${AI_API_PREFIX}/chat/turns/stream`, {
    method: 'POST',
    credentials: 'same-origin',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      ...csrfHeaders
    },
    body: JSON.stringify(payload),
    signal: callbacks.signal
  })

  if (response.status === 401) {
    throw new UnauthorizedRequestError(undefined, 401)
  }
  if (!response.ok || !response.body) {
    throw new RequestError(`Streaming request failed (HTTP ${response.status})`, response.status)
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let finalResponse: ChatTurnResponse | null = null
  let streamError: RequestError | null = null

  const dispatchFrame = (rawFrame: string): void => {
    const lines = rawFrame.split(/\r?\n/)
    let eventName = 'message'
    const dataParts: string[] = []
    for (const line of lines) {
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim()
      } else if (line.startsWith('data:')) {
        const piece = line.slice(5)
        dataParts.push(piece.startsWith(' ') ? piece.slice(1) : piece)
      }
    }
    if (dataParts.length === 0) return
    const rawData = dataParts.join('\n')
    let parsed: Record<string, unknown>
    try {
      parsed = JSON.parse(rawData) as Record<string, unknown>
    } catch {
      return
    }

    if (eventName === 'status' && typeof parsed.stage === 'string') {
      callbacks.onStatus?.(parsed.stage)
    } else if (eventName === 'node_event') {
      callbacks.onNodeEvent?.(parsed as unknown as ChatStreamNodeEvent)
    } else if (eventName === 'citation' && Array.isArray(parsed)) {
      callbacks.onCitations?.(parsed as unknown as KnowledgeCitation[])
    } else if (eventName === 'delta' && typeof parsed.text === 'string') {
      callbacks.onDelta?.(parsed.text)
    } else if (eventName === 'done') {
      finalResponse = parsed as unknown as ChatTurnResponse
      callbacks.onDone?.(finalResponse)
    } else if (eventName === 'error') {
      const message = typeof parsed.message === 'string' ? parsed.message : '对话处理失败，请重试'
      const code = typeof parsed.code === 'string' ? parsed.code : undefined
      const traceId = typeof parsed.traceId === 'string' ? parsed.traceId : undefined
      streamError = new RequestError(message, 500, { code, traceId, fromServer: true })
    }
  }

  while (true) {
    const { done, value } = await reader.read()
    if (done) break
    buffer += decoder.decode(value, { stream: true })
    const frames = buffer.split(/\r?\n\r?\n/)
    buffer = frames.pop() ?? ''
    for (const frame of frames) {
      if (frame.trim()) {
        dispatchFrame(frame)
      }
    }
  }
  buffer += decoder.decode()
  if (buffer.trim()) {
    dispatchFrame(buffer)
  }

  if (streamError) {
    throw streamError
  }
  if (!finalResponse) {
    throw new RequestError('Stream completed without final response')
  }
  return finalResponse
}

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
