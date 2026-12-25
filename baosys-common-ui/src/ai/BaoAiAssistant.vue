<template>
  <div class="bao-ai-root">
    <button
      type="button"
      class="bao-ai-fab"
      :title="labels.title"
      @click="openDrawer"
    >
      <IconRobot class="bao-ai-fab-icon" />
      <span class="bao-ai-fab-text">{{ labels.fab }}</span>
    </button>

    <ADrawer
      v-model:visible="visible"
      :title="`${labels.title} (${sourceSystemCode})`"
      :width="460"
      :footer="false"
      @close="handleDrawerClose"
    >
      <div class="bao-ai-drawer-body">
        <div class="bao-ai-toolbar">
          <ASpace size="small">
            <ACheckbox v-model="autoSpeak">{{ labels.autoSpeak }}</ACheckbox>
            <AButton
              v-if="speaking"
              size="mini"
              status="warning"
              @click="stopSpeaking"
            >
              {{ labels.stopSpeak }}
            </AButton>
          </ASpace>
          <ASpace size="mini">
            <AButton
              size="mini"
              @click="resetSession"
            >
              {{ labels.newChat }}
            </AButton>
          </ASpace>
        </div>

        <div
          v-if="workflow && workflow.status !== 'IDLE'"
          class="bao-ai-workflow"
        >
          <div class="bao-ai-workflow-head">
            <span>
              <strong>{{ workflow.templateName }}</strong>
              <ATag
                color="orange"
                size="small"
                style="margin-left: 6px"
              >
                {{ workflow.status }}
              </ATag>
            </span>
            <AButton
              size="mini"
              status="danger"
              :loading="busy"
              @click="handleCancelWorkflow"
            >
              {{ labels.cancel }}
            </AButton>
          </div>
          <div
            v-if="workflow.stepNames && workflow.stepNames.length > 1"
            class="bao-ai-steps-bar"
          >
            <span
              v-for="(stepName, idx) in workflow.stepNames"
              :key="idx"
              class="bao-ai-step-pill"
            >
              {{ idx + 1 }}. {{ stepName }}
            </span>
          </div>
          <div class="bao-ai-slots">
            <ATag
              v-for="slot in workflow.slots"
              :key="slot.slotKey"
              size="small"
              :color="
                slot.filled
                  ? 'green'
                  : workflow.currentSlotKey === slot.slotKey
                    ? 'arcoblue'
                    : 'gray'
              "
            >
              {{ slot.filled ? '✓' : workflow.currentSlotKey === slot.slotKey ? '●' : '○' }}
              {{ slot.label }}
            </ATag>
          </div>
        </div>

        <div
          ref="listRef"
          class="bao-ai-messages"
        >
          <div
            v-if="messages.length === 0"
            class="bao-ai-empty"
          >
            {{ labels.welcome }}
          </div>

          <div
            v-for="msg in messages"
            :key="msg.id"
            class="bao-ai-msg-row"
            :class="msg.role === 'USER' ? 'is-user' : 'is-ai'"
          >
            <div class="bao-ai-bubble">
              <div>
                <template v-if="msg.content">{{ msg.content }}</template>
                <span
                  v-else-if="busy && msg.role === 'ASSISTANT'"
                  class="bao-ai-streaming-stage"
                >
                  {{ streamingStage || labels.thinking }}
                </span>
              </div>
              <WorkflowStepTimeline
                v-if="msg.stepResults && msg.stepResults.length > 0"
                :steps="msg.stepResults"
              />
              <details
                v-if="msg.citations && msg.citations.length > 0"
                class="bao-ai-citations"
              >
                <summary class="bao-ai-citations-summary">
                  {{ labels.citations }} ({{ msg.citations.length }})
                </summary>
                <div
                  v-for="cit in msg.citations"
                  :key="`${cit.documentId}-${cit.chunkId}`"
                  class="bao-ai-citation-item"
                >
                  <div class="bao-ai-citation-head">
                    <ATag
                      size="small"
                      color="purple"
                    >
                      [{{ cit.index }}]
                    </ATag>
                    <strong>{{ cit.documentTitle }}</strong>
                    <span class="bao-ai-citation-kb">{{ cit.knowledgeBaseName }}</span>
                  </div>
                  <div class="bao-ai-citation-snippet">{{ cit.snippet }}</div>
                </div>
              </details>
              <div
                v-if="msg.role === 'ASSISTANT' && msg.content"
                class="bao-ai-bubble-actions"
              >
                <AButton
                  size="mini"
                  type="text"
                  @click="speakText(msg.content)"
                >
                  {{ labels.replay }}
                </AButton>
              </div>
            </div>
          </div>

          <div
            v-if="workflow && workflow.lookupCandidates.length > 0"
            class="bao-ai-card"
          >
            <div class="bao-ai-card-title">{{ labels.chooseCandidate }}</div>
            <ASpace wrap>
              <AButton
                v-for="cand in workflow.lookupCandidates"
                :key="cand.index"
                size="mini"
                type="outline"
                :disabled="busy"
                @click="sendMessage(String(cand.index))"
              >
                {{ cand.index }}. {{ cand.label }}
              </AButton>
            </ASpace>
          </div>

          <WorkflowWidgetCard
            v-if="workflow && workflow.status === 'SLOT_COLLECTING' && workflow.activeWidget"
            :widget="workflow.activeWidget"
            :busy="busy"
            compact
            class="bao-ai-widget-wrap"
            @submit="handleWidgetSubmit"
          />

          <div
            v-else-if="workflow && workflow.currentSlotSensitive && workflow.currentSlotKey"
            class="bao-ai-card is-warn"
          >
            <div class="bao-ai-card-title">{{ labels.secureTitle }}</div>
            <div class="bao-ai-secure-row">
              <AInputPassword
                v-model="secureValue"
                :placeholder="workflow.currentSlotLabel || workflow.currentSlotKey"
                allow-clear
                @press-enter="handleSecureSubmit"
              />
              <AButton
                type="primary"
                size="small"
                :loading="busy"
                @click="handleSecureSubmit"
              >
                {{ labels.submit }}
              </AButton>
            </div>
          </div>

          <WorkflowConfirmCard
            v-if="workflow && workflow.status === 'WAITING_CONFIRM' && workflow.pendingConfirmation"
            :confirmation="workflow.pendingConfirmation"
            :busy="busy"
            compact
            class="bao-ai-widget-wrap"
            @confirm="handleConfirm"
            @cancel="handleCancelWorkflow"
            @edit-slot="handleEditSlot"
          />
        </div>

        <div class="bao-ai-composer">
          <AButton
            size="small"
            :type="recording ? 'primary' : 'outline'"
            :status="recording ? 'danger' : 'normal'"
            :loading="transcribing"
            :disabled="busy"
            @click="toggleVoice"
          >
            {{
              transcribing
                ? labels.transcribing
                : recording
                  ? `${labels.stopVoice} (${recordSec}s)`
                  : labels.voice
            }}
          </AButton>
          <AInput
            v-model="draft"
            :placeholder="labels.placeholder"
            :disabled="busy || recording"
            @press-enter="handleSend"
          />
          <AButton
            type="primary"
            size="small"
            :loading="busy"
            :disabled="!draft.trim() || recording"
            @click="handleSend"
          >
            {{ labels.send }}
          </AButton>
        </div>
      </div>
    </ADrawer>
  </div>
</template>

<script setup lang="ts">
import { AxiosError } from 'axios'
import { computed, nextTick, onBeforeUnmount, ref } from 'vue'
import {
  Button as AButton,
  Checkbox as ACheckbox,
  Drawer as ADrawer,
  Input as AInput,
  InputPassword as AInputPassword,
  Message,
  Space as ASpace,
  Tag as ATag
} from '@arco-design/web-vue'
import { IconRobot } from '@arco-design/web-vue/es/icon'
import '@arco-design/web-vue/es/button/style/css.js'
import '@arco-design/web-vue/es/checkbox/style/css.js'
import '@arco-design/web-vue/es/drawer/style/css.js'
import '@arco-design/web-vue/es/input/style/css.js'
import '@arco-design/web-vue/es/message/style/css.js'
import '@arco-design/web-vue/es/space/style/css.js'
import '@arco-design/web-vue/es/tag/style/css.js'
import { authVersion, refreshLogin } from '@baosys/common-ui/authCoordinator'
import { useLocale } from '@baosys/common-ui/i18n'
import {
  createRequests,
  DEFAULT_CSRF_PATH,
  RequestError,
  type CsrfMode
} from '@baosys/common-ui/request'
import WorkflowConfirmCard from './WorkflowConfirmCard.vue'
import WorkflowStepTimeline from './WorkflowStepTimeline.vue'
import WorkflowWidgetCard from './WorkflowWidgetCard.vue'
import type {
  AiKnowledgeCitation,
  AiPendingConfirmation,
  AiSubmitWidgetInputPayload,
  AiWorkflowActiveWidget,
  AiWorkflowStepExecution
} from './types'
import { createVoicePlayer, createVoiceRecorder, type VoiceTtsPayload } from './voice'

interface AssistantSlotState {
  slotKey: string
  label: string
  sensitive: boolean
  filled: boolean
}

interface AssistantCandidate {
  index: number
  label: string
}

interface AssistantWorkflow {
  status: string
  templateName: string | null
  currentSlotKey: string | null
  currentSlotLabel: string | null
  currentSlotSensitive: boolean
  slots: AssistantSlotState[]
  lookupCandidates: AssistantCandidate[]
  pendingConfirmation: AiPendingConfirmation | null
  activeWidget?: AiWorkflowActiveWidget | null
  stepNames?: string[]
}

interface AssistantTurnResponse {
  sessionUuid: string
  replyText: string
  workflow: AssistantWorkflow
  stepResults?: AiWorkflowStepExecution[]
  citations?: AiKnowledgeCitation[]
}

interface AssistantVoiceCaps {
  asrMode: 'SERVER' | 'BROWSER'
  ttsMode: 'SERVER' | 'BROWSER'
}

interface AssistantMessage {
  id: number
  role: 'USER' | 'ASSISTANT'
  content: string
  stepResults?: AiWorkflowStepExecution[]
  citations?: AiKnowledgeCitation[]
}

const props = withDefaults(
  defineProps<{
    sourceSystemCode: string
    aiApiPrefix?: string
    csrfPath?: string
    csrfEnabled?: CsrfMode
  }>(),
  {
    aiApiPrefix: '/api/baosys-ai/v1'
  }
)

const authPrefix = '/api/baosys-manager/v1/browser-auth'
const aiRequests = createRequests({
  csrfPath: props.csrfPath,
  csrfEnabled: props.csrfEnabled,
  authPrefix,
  async recoverSession(sent, assertActive) {
    await refreshLogin(
      sent,
      async () => {
        assertActive()
        await aiRequests.perform<void>(
          { method: 'POST', url: `${authPrefix}/refresh`, data: {} },
          true
        )
        assertActive()
      },
      (failure) => failure instanceof AxiosError && failure.response?.status === 401
    )
  }
})

const { locale } = useLocale()
const labels = computed(() =>
  locale.value === 'en-US'
    ? {
        fab: 'AI Voice',
        title: 'BaoSys AI Assistant',
        autoSpeak: 'Auto Speak',
        stopSpeak: 'Stop',
        newChat: 'New Chat',
        cancel: 'Cancel',
        welcome: 'Ask by voice or text to query or operate this subsystem.',
        replay: 'Speak',
        chooseCandidate: 'Select candidate',
        secureTitle: 'Secure Input (never sent to LLM)',
        submit: 'Submit',
        confirmTitle: 'Confirm Action',
        confirmExec: 'Confirm',
        voice: 'Voice',
        stopVoice: 'Stop',
        transcribing: 'ASR...',
        placeholder: 'Type or speak a command...',
        send: 'Send',
        emptyVoice: 'No speech detected',
        routing: 'Analyzing intent...',
        retrievingKb: 'Searching knowledge base...',
        thinking: 'Thinking...',
        citations: 'References'
      }
    : {
        fab: 'AI 助手',
        title: 'BaoSys AI 语音助手',
        autoSpeak: '自动语音播报',
        stopSpeak: '停止播报',
        newChat: '新对话',
        cancel: '取消',
        welcome: '直接说话或输入指令，我可理解意图、引导补参并安全调用当前子系统接口。',
        replay: '朗读',
        chooseCandidate: '请选择候选项',
        secureTitle: '安全参数录入（明文不经大模型、不落库）',
        submit: '安全提交',
        confirmTitle: '高危操作确认',
        confirmExec: '确认执行',
        voice: '语音',
        stopVoice: '完成',
        transcribing: '识别中',
        placeholder: '输入指令或点左侧语音说话...',
        send: '发送',
        emptyVoice: '未识别到有效语音',
        routing: '正在分析意图...',
        retrievingKb: '正在检索企业知识库...',
        thinking: '正在思考...',
        citations: '知识库引用'
      }
)

const visible = ref(false)
const autoSpeak = ref(true)
const busy = ref(false)
const streamingStage = ref('')
const sessionUuid = ref<string | null>(null)
const workflow = ref<AssistantWorkflow | null>(null)
const messages = ref<AssistantMessage[]>([])
const draft = ref('')
const secureValue = ref('')
const listRef = ref<HTMLElement | null>(null)
const voiceCaps = ref<AssistantVoiceCaps>({ asrMode: 'BROWSER', ttsMode: 'BROWSER' })

let seq = 1
let capsLoaded = false
let csrfDisabledCache = false
let activeStreamController: AbortController | null = null

const resolvePageContext = (): Record<string, string> => {
  const ctx: Record<string, string> = {
    systemCode: props.sourceSystemCode
  }
  if (typeof window !== 'undefined') {
    if (window.location.pathname) ctx.path = window.location.pathname
    if (window.location.hash) ctx.hash = window.location.hash
  }
  if (typeof document !== 'undefined' && document.title) {
    ctx.title = document.title
  }
  return ctx
}

const resolveStreamCsrfHeader = async (): Promise<Record<string, string>> => {
  if (props.csrfEnabled === false || csrfDisabledCache) {
    return {}
  }
  const endpoint = props.csrfPath ?? DEFAULT_CSRF_PATH
  try {
    const resp = await fetch(endpoint, { method: 'GET', credentials: 'same-origin' })
    if (!resp.ok) return {}
    const raw = (await resp.json()) as Record<string, unknown>
    const payload =
      raw && typeof raw.data === 'object' && raw.data !== null
        ? (raw.data as Record<string, unknown>)
        : raw
    if (payload.enabled === false) {
      if (props.csrfEnabled !== true) csrfDisabledCache = true
      return {}
    }
    if (typeof payload.headerName === 'string' && typeof payload.token === 'string') {
      return { [payload.headerName]: payload.token }
    }
  } catch {
    // Non-fatal: let the streaming POST proceed and surface server status if CSRF is required.
  }
  return {}
}

const abortActiveStream = (): void => {
  if (activeStreamController) {
    activeStreamController.abort()
    activeStreamController = null
  }
}

const voicePlayer = createVoicePlayer((text) =>
  aiRequests.post<VoiceTtsPayload, { text: string }>(
    `${props.aiApiPrefix}/voice/tts`,
    { text },
    { timeout: 35_000 }
  )
)
const voiceRecorder = createVoiceRecorder(async (wav) => {
  const fd = new FormData()
  fd.append('file', wav, 'voice.wav')
  fd.append('format', 'wav')
  const res = await aiRequests.post<{ text: string }, FormData>(
    `${props.aiApiPrefix}/voice/asr`,
    fd,
    { timeout: 45_000, headers: { 'Content-Type': undefined } }
  )
  return res.text
})

const { recording, transcribing, durationSec: recordSec } = voiceRecorder
const { speaking } = voicePlayer

const scrollBottom = async (): Promise<void> => {
  await nextTick()
  if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
}

const stopSpeaking = (): void => {
  voicePlayer.stop()
}

const speakText = async (text: string): Promise<void> => {
  await voicePlayer.speak(text, {
    mode: voiceCaps.value.ttsMode,
    lang: locale.value === 'en-US' ? 'en-US' : 'zh-CN'
  })
}

const openDrawer = async (): Promise<void> => {
  visible.value = true
  if (!capsLoaded) {
    capsLoaded = true
    try {
      voiceCaps.value = await aiRequests.get<AssistantVoiceCaps>(
        `${props.aiApiPrefix}/voice/capabilities`
      )
    } catch {
      // Non-fatal fallback to browser voice.
    }
  }
}

const handleDrawerClose = (): void => {
  stopSpeaking()
  abortActiveStream()
}

const resetSession = (): void => {
  stopSpeaking()
  abortActiveStream()
  sessionUuid.value = null
  workflow.value = null
  messages.value = []
  secureValue.value = ''
  streamingStage.value = ''
}

onBeforeUnmount(() => {
  stopSpeaking()
  abortActiveStream()
})

const reportError = (err: unknown): void => {
  if (err instanceof DOMException && err.name === 'AbortError') {
    return
  }
  if (err instanceof RequestError) {
    Message.error(err.traceId ? `${err.message} (${err.traceId})` : err.message)
  } else if (err instanceof Error) {
    Message.error(err.message)
  } else {
    Message.error('AI service unavailable')
  }
}

const applyResponse = async (res: AssistantTurnResponse): Promise<void> => {
  sessionUuid.value = res.sessionUuid
  workflow.value = res.workflow
  messages.value.push({
    id: seq++,
    role: 'ASSISTANT',
    content: res.replyText,
    stepResults: res.stepResults,
    citations: res.citations
  })
  await scrollBottom()
  if (autoSpeak.value && res.replyText) void speakText(res.replyText)
}

const openSseStream = async (
  body: Record<string, unknown>,
  signal: AbortSignal
): Promise<Response> => {
  const sendFetch = async (): Promise<Response> => {
    const csrfHeaders = await resolveStreamCsrfHeader()
    return fetch(`${props.aiApiPrefix}/chat/turns/stream`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        ...csrfHeaders
      },
      body: JSON.stringify(body),
      signal
    })
  }

  let response = await sendFetch()
  if (response.status === 401) {
    const sentVersion = authVersion()
    await refreshLogin(
      sentVersion,
      async () => {
        await aiRequests.perform<void>(
          { method: 'POST', url: `${authPrefix}/refresh`, data: {} },
          true
        )
      },
      (failure) => failure instanceof AxiosError && failure.response?.status === 401
    )
    response = await sendFetch()
  }
  return response
}

const sendMessage = async (text: string, inputMode: 'TEXT' | 'VOICE' = 'TEXT'): Promise<void> => {
  const trimmed = text.trim()
  if (!trimmed || busy.value) return
  stopSpeaking()
  abortActiveStream()
  const mask = workflow.value?.currentSlotSensitive === true
  messages.value.push({ id: seq++, role: 'USER', content: mask ? '******' : trimmed })
  draft.value = ''
  await scrollBottom()

  const placeholderId = seq++
  messages.value.push({ id: placeholderId, role: 'ASSISTANT', content: '' })
  await scrollBottom()

  busy.value = true
  streamingStage.value = labels.value.routing
  const controller = new AbortController()
  activeStreamController = controller

  try {
    const response = await openSseStream(
      {
        sessionUuid: sessionUuid.value ?? undefined,
        sourceSystemCode: props.sourceSystemCode,
        message: trimmed,
        inputMode,
        voiceReply: autoSpeak.value,
        pageContext: resolvePageContext()
      },
      controller.signal
    )
    if (!response.ok || !response.body) {
      throw new RequestError(`Streaming request failed (HTTP ${response.status})`, response.status)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder('utf-8')
    let buffer = ''
    let finalResponse: AssistantTurnResponse | null = null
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
      let parsed: unknown
      try {
        parsed = JSON.parse(dataParts.join('\n'))
      } catch {
        return
      }

      const target = messages.value.find((m) => m.id === placeholderId)
      if (eventName === 'status' && parsed && typeof parsed === 'object') {
        const stage = (parsed as Record<string, unknown>).stage
        if (stage === 'routing') streamingStage.value = labels.value.routing
        else if (stage === 'retrieving_kb') streamingStage.value = labels.value.retrievingKb
        else streamingStage.value = labels.value.thinking
      } else if (eventName === 'node_event' && parsed && typeof parsed === 'object') {
        const label = (parsed as Record<string, unknown>).label
        if (typeof label === 'string' && label.trim()) {
          streamingStage.value = label
        }
      } else if (eventName === 'citation' && Array.isArray(parsed) && target) {
        target.citations = parsed as AiKnowledgeCitation[]
      } else if (eventName === 'delta' && parsed && typeof parsed === 'object' && target) {
        const piece = (parsed as Record<string, unknown>).text
        if (typeof piece === 'string' && piece) {
          target.content += piece
          void scrollBottom()
        }
      } else if (eventName === 'done' && parsed && typeof parsed === 'object') {
        finalResponse = parsed as AssistantTurnResponse
      } else if (eventName === 'error' && parsed && typeof parsed === 'object') {
        const errObj = parsed as Record<string, unknown>
        const message = typeof errObj.message === 'string' ? errObj.message : 'AI service error'
        const code = typeof errObj.code === 'string' ? errObj.code : undefined
        const traceId = typeof errObj.traceId === 'string' ? errObj.traceId : undefined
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
        if (frame.trim()) dispatchFrame(frame)
      }
    }
    buffer += decoder.decode()
    if (buffer.trim()) dispatchFrame(buffer)

    if (streamError) {
      throw streamError
    }
    if (!finalResponse) {
      throw new RequestError('Stream completed without final response')
    }

    const doneRes: AssistantTurnResponse = finalResponse
    sessionUuid.value = doneRes.sessionUuid
    workflow.value = doneRes.workflow
    const target = messages.value.find((m) => m.id === placeholderId)
    if (target) {
      target.content = doneRes.replyText
      target.stepResults = doneRes.stepResults
      if (doneRes.citations && doneRes.citations.length > 0) {
        target.citations = doneRes.citations
      }
    }
    await scrollBottom()
    if (autoSpeak.value && doneRes.replyText) void speakText(doneRes.replyText)
  } catch (err) {
    messages.value = messages.value.filter((m) => m.id !== placeholderId)
    reportError(err)
  } finally {
    if (activeStreamController === controller) {
      activeStreamController = null
    }
    busy.value = false
    streamingStage.value = ''
  }
}

const handleSend = (): void => {
  void sendMessage(draft.value)
}

const handleSecureSubmit = async (): Promise<void> => {
  if (!sessionUuid.value || !workflow.value?.currentSlotKey || !secureValue.value.trim()) return
  const val = secureValue.value
  secureValue.value = ''
  messages.value.push({ id: seq++, role: 'USER', content: '******' })
  await scrollBottom()
  busy.value = true
  try {
    const res = await aiRequests.post<AssistantTurnResponse, { slotKey: string; value: string }>(
      `${props.aiApiPrefix}/chat/turns/${encodeURIComponent(sessionUuid.value)}/secure-slot`,
      { slotKey: workflow.value.currentSlotKey, value: val },
      { timeout: 60_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
  }
}

const formatWidgetSubmitPreview = (payload: AiSubmitWidgetInputPayload): string => {
  const parts: string[] = []
  for (const [k, v] of Object.entries(payload.values || {})) {
    const label = workflow.value?.slots.find((s) => s.slotKey === k)?.label || k
    if (Array.isArray(v)) {
      parts.push(`${label}=${v.length <= 3 ? v.join(', ') : `${v.length}项`}`)
    } else {
      parts.push(`${label}=${String(v)}`)
    }
  }
  for (const k of Object.keys(payload.sensitiveValues || {})) {
    const label = workflow.value?.slots.find((s) => s.slotKey === k)?.label || k
    parts.push(`${label}=******`)
  }
  return parts.length > 0 ? parts.join('，') : '******'
}

const handleWidgetSubmit = async (payload: AiSubmitWidgetInputPayload): Promise<void> => {
  if (!sessionUuid.value || busy.value) return
  stopSpeaking()
  messages.value.push({ id: seq++, role: 'USER', content: formatWidgetSubmitPreview(payload) })
  await scrollBottom()
  busy.value = true
  try {
    const res = await aiRequests.post<AssistantTurnResponse, AiSubmitWidgetInputPayload>(
      `${props.aiApiPrefix}/chat/turns/${encodeURIComponent(sessionUuid.value)}/widget-input`,
      payload,
      { timeout: 60_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
  }
}

const handleEditSlot = async (slotKey: string): Promise<void> => {
  if (!sessionUuid.value || busy.value) return
  busy.value = true
  try {
    const res = await aiRequests.post<AssistantTurnResponse, Record<string, never>>(
      `${props.aiApiPrefix}/chat/turns/${encodeURIComponent(sessionUuid.value)}/edit-slot/${encodeURIComponent(slotKey)}`,
      {},
      { timeout: 15_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
  }
}

const handleConfirm = async (): Promise<void> => {
  if (!sessionUuid.value || busy.value) return
  busy.value = true
  try {
    const res = await aiRequests.post<AssistantTurnResponse, Record<string, never>>(
      `${props.aiApiPrefix}/chat/turns/${encodeURIComponent(sessionUuid.value)}/confirm`,
      {},
      { timeout: 60_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
  }
}

const handleCancelWorkflow = async (): Promise<void> => {
  if (!sessionUuid.value || busy.value) return
  busy.value = true
  try {
    const res = await aiRequests.post<AssistantTurnResponse, Record<string, never>>(
      `${props.aiApiPrefix}/chat/turns/${encodeURIComponent(sessionUuid.value)}/cancel`,
      {},
      { timeout: 15_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
  }
}

const toggleVoice = async (): Promise<void> => {
  if (recording.value) {
    try {
      const text = await voiceRecorder.stopRecording()
      if (!text.trim()) {
        Message.info(labels.value.emptyVoice)
        return
      }
      await sendMessage(text, 'VOICE')
    } catch (err) {
      reportError(err)
    }
    return
  }

  stopSpeaking()
  try {
    await voiceRecorder.startRecording(
      voiceCaps.value.asrMode,
      locale.value === 'en-US' ? 'en-US' : 'zh-CN'
    )
  } catch (err) {
    reportError(err)
  }
}
</script>

<style scoped>
.bao-ai-fab {
  position: fixed;
  right: 24px;
  bottom: 24px;
  z-index: 1000;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 10px 16px;
  border: none;
  border-radius: 999px;
  background-color: rgb(var(--primary-6));
  color: #fff;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.22);
}

.bao-ai-fab:hover {
  background-color: rgb(var(--primary-5));
}

.bao-ai-fab-icon {
  font-size: 18px;
}

.bao-ai-drawer-body {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 96px);
}

.bao-ai-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--color-border-2);
}

.bao-ai-workflow {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background-color: var(--color-fill-1);
  border: 1px solid var(--color-border-2);
}

.bao-ai-workflow-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
  font-size: 12px;
}

.bao-ai-slots {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.bao-ai-steps-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 6px;
}

.bao-ai-step-pill {
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 4px;
  background: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  color: var(--color-text-2);
}

.bao-ai-widget-wrap {
  margin: 10px 0;
}

.bao-ai-messages {
  flex: 1;
  overflow-y: auto;
  padding: 12px 0;
}

.bao-ai-empty {
  padding: 24px 12px;
  text-align: center;
  color: var(--color-text-3);
  font-size: 13px;
}

.bao-ai-msg-row {
  display: flex;
  margin-bottom: 10px;
}

.bao-ai-msg-row.is-user {
  justify-content: flex-end;
}

.bao-ai-bubble {
  max-width: 85%;
  padding: 8px 12px;
  border-radius: 8px;
  font-size: 13px;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.5;
}

.is-user .bao-ai-bubble {
  background-color: rgb(var(--primary-6));
  color: #fff;
}

.is-ai .bao-ai-bubble {
  background-color: var(--color-fill-2);
  color: var(--color-text-1);
}

.bao-ai-bubble-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 2px;
}

.bao-ai-streaming-stage {
  color: var(--color-text-3);
  font-size: 12px;
}

.bao-ai-citations {
  margin-top: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  background-color: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  font-size: 12px;
}

.bao-ai-citations-summary {
  cursor: pointer;
  font-weight: 500;
  color: rgb(var(--primary-6));
}

.bao-ai-citation-item {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px dashed var(--color-border-2);
}

.bao-ai-citation-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}

.bao-ai-citation-kb {
  color: var(--color-text-3);
  font-size: 11px;
}

.bao-ai-citation-snippet {
  margin-top: 4px;
  color: var(--color-text-2);
  line-height: 1.45;
}

.bao-ai-card {
  margin: 10px 0;
  padding: 10px;
  border-radius: 6px;
  border: 1px solid var(--color-border-2);
  background-color: var(--color-fill-1);
}

.bao-ai-card.is-warn {
  border-color: rgb(var(--warning-6));
}

.bao-ai-card.is-danger {
  border-color: rgb(var(--danger-6));
}

.bao-ai-card-title {
  margin-bottom: 8px;
  font-size: 12px;
  font-weight: 600;
}

.bao-ai-secure-row {
  display: flex;
  gap: 6px;
}

.bao-ai-params {
  margin: 0 0 8px;
  padding: 8px;
  border-radius: 4px;
  background-color: var(--color-bg-2);
  font-size: 12px;
  white-space: pre-wrap;
}

.bao-ai-composer {
  display: flex;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--color-border-2);
}
</style>
