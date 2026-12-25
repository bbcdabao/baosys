<template>
  <PageContainer>
    <PageHeader
      :title="t('chat.title')"
      :subtitle="t('chat.subtitle')"
    >
      <template #actions>
        <a-space>
          <a-tag
            v-if="voiceCaps"
            color="purple"
            size="small"
          >
            {{
              t('chat.voiceChannelTag', {
                asr: voiceCaps.asrModelName,
                tts: voiceCaps.ttsModelName
              })
            }}
          </a-tag>
          <a-checkbox v-model="autoSpeak">{{ t('chat.autoSpeak') }}</a-checkbox>
          <a-button
            v-if="voicePlayer.speaking.value"
            size="small"
            status="warning"
            @click="voicePlayer.stop"
          >
            {{ t('chat.stopSpeak') }}
          </a-button>
          <span>{{ t('chat.sourceSystemLabel') }}:</span>
          <a-select
            v-model="sourceSystemCode"
            style="width: 110px"
            size="small"
          >
            <a-option value="MGR">MGR</a-option>
            <a-option value="AI">AI</a-option>
          </a-select>
          <a-button
            type="primary"
            size="small"
            @click="startNewSession"
          >
            {{ t('chat.newSession') }}
          </a-button>
        </a-space>
      </template>
    </PageHeader>

    <div class="chat-shell">
      <aside class="session-sidebar">
        <div class="sidebar-header">
          <span>{{ t('chat.sessionsTitle') }}</span>
          <a-button
            size="mini"
            type="text"
            :loading="loadingSessions"
            @click="loadSessions"
          >
            {{ t('common.refresh') }}
          </a-button>
        </div>

        <div
          v-if="sessions.length === 0"
          class="sidebar-empty"
        >
          {{ t('chat.noSessions') }}
        </div>

        <div
          v-else
          class="session-list"
        >
          <div
            v-for="item in sessions"
            :key="item.sessionUuid"
            class="session-item"
            :class="{ active: item.sessionUuid === activeSessionUuid }"
            @click="selectSession(item.sessionUuid)"
          >
            <div class="session-title">{{ item.title || item.sessionUuid.slice(0, 8) }}</div>
            <div class="session-meta">
              <a-tag
                size="small"
                :color="item.workflowStatus === 'IDLE' ? 'gray' : 'arcoblue'"
              >
                {{ item.workflowStatus }}
              </a-tag>
              <a-button
                size="mini"
                type="text"
                status="danger"
                @click.stop="handleDeleteSession(item.sessionUuid)"
              >
                {{ t('common.delete') }}
              </a-button>
            </div>
          </div>
        </div>
      </aside>

      <section class="chat-main">
        <div
          v-if="workflow && workflow.status !== 'IDLE'"
          class="workflow-banner"
        >
          <div class="workflow-banner-top">
            <a-space>
              <a-tag color="arcoblue">{{ t('chat.activeWorkflow') }}</a-tag>
              <strong>{{ workflow.templateName }}</strong>
              <span class="workflow-code">({{ workflow.templateCode }})</span>
              <a-tag color="orange">{{ workflow.status }}</a-tag>
            </a-space>
            <a-button
              size="mini"
              status="danger"
              :loading="busy"
              @click="handleCancelWorkflow"
            >
              {{ t('chat.cancelWorkflow') }}
            </a-button>
          </div>
          <div
            v-if="workflow.stepNames && workflow.stepNames.length > 1"
            class="workflow-steps-strip"
          >
            <a-tag
              v-for="(stepName, idx) in workflow.stepNames"
              :key="idx"
              size="small"
              color="purple"
            >
              {{ idx + 1 }}. {{ stepName }}
            </a-tag>
          </div>
          <div class="slot-progress-bar">
            <a-tag
              v-for="slot in workflow.slots"
              :key="slot.slotKey"
              :color="slotTagColor(slot)"
              size="small"
            >
              {{ slot.filled ? '✓' : workflow.currentSlotKey === slot.slotKey ? '●' : '○' }}
              {{ slot.label }}{{ slot.filled && slot.displayValue ? `: ${slot.displayValue}` : '' }}
            </a-tag>
          </div>
        </div>

        <div
          ref="messageListRef"
          class="message-area"
        >
          <div
            v-if="messages.length === 0"
            class="welcome-panel"
          >
            <h3>{{ t('chat.welcomeTitle') }}</h3>
            <p>{{ t('chat.welcomeHint') }}</p>
            <a-space
              wrap
              class="quick-chips"
            >
              <a-button
                v-for="q in quickPrompts"
                :key="q"
                size="small"
                @click="sendQuickPrompt(q)"
              >
                {{ q }}
              </a-button>
            </a-space>
          </div>

          <div
            v-for="msg in messages"
            :key="msg.id"
            class="msg-row"
            :class="msg.role === 'USER' ? 'msg-user' : 'msg-assistant'"
          >
            <div class="msg-bubble">
              <div class="msg-content">
                <template v-if="msg.content">{{ msg.content }}</template>
                <span
                  v-else-if="busy && msg.role !== 'USER'"
                  class="streaming-stage"
                >
                  {{ streamingStage || t('chat.sending') }}
                </span>
              </div>
              <div
                v-if="msg.role !== 'USER' && msg.content"
                class="msg-actions"
              >
                <a-button
                  size="mini"
                  type="text"
                  @click="speakReply(msg.content)"
                >
                  {{ t('chat.replayVoice') }}
                </a-button>
              </div>
              <WorkflowStepTimeline
                v-if="resolveMessageSteps(msg).length > 0"
                :steps="resolveMessageSteps(msg)"
              />
              <details
                v-if="resolveMessageCitations(msg).length > 0"
                class="citation-box"
              >
                <summary class="citation-summary">
                  {{ t('chat.citationsTitle', { count: resolveMessageCitations(msg).length }) }}
                </summary>
                <div
                  v-for="cit in resolveMessageCitations(msg)"
                  :key="`${cit.documentId}-${cit.chunkId}`"
                  class="citation-item"
                >
                  <div class="citation-head">
                    <a-tag
                      size="small"
                      color="purple"
                    >
                      [{{ cit.index }}]
                    </a-tag>
                    <strong>{{ cit.documentTitle }}</strong>
                    <span class="citation-kb">{{ cit.knowledgeBaseName }}</span>
                    <span class="citation-score">{{ cit.score.toFixed(3) }}</span>
                  </div>
                  <div class="citation-snippet">{{ cit.snippet }}</div>
                </div>
              </details>
              <div
                v-if="msg.extractedData !== undefined && msg.extractedData !== null"
                class="exec-card"
              >
                <div class="exec-card-header">
                  <span>{{ t('chat.execResultTitle') }}</span>
                  <a-space size="mini">
                    <a-tag
                      v-if="msg.executionHttpStatus"
                      size="small"
                      :color="msg.executionSuccess ? 'green' : 'red'"
                    >
                      HTTP {{ msg.executionHttpStatus }}
                    </a-tag>
                    <span
                      v-if="msg.auditId"
                      class="audit-ref"
                    >
                      {{ t('chat.auditRef') }} #{{ msg.auditId }}
                    </span>
                  </a-space>
                </div>
                <pre class="exec-json">{{ JSON.stringify(msg.extractedData, null, 2) }}</pre>
              </div>
            </div>
          </div>

          <div
            v-if="workflow && workflow.lookupCandidates.length > 0"
            class="action-card"
          >
            <div class="action-card-title">{{ t('chat.lookupTitle') }}</div>
            <a-space wrap>
              <a-button
                v-for="cand in workflow.lookupCandidates"
                :key="cand.index"
                size="small"
                type="outline"
                :disabled="busy"
                @click="sendQuickPrompt(String(cand.index))"
              >
                {{ cand.index }}. {{ cand.label }}
              </a-button>
            </a-space>
          </div>

          <WorkflowWidgetCard
            v-if="workflow && workflow.status === 'SLOT_COLLECTING' && workflow.activeWidget"
            :widget="workflow.activeWidget"
            :busy="busy"
            @submit="handleWidgetSubmit"
          />

          <div
            v-else-if="workflow && workflow.currentSlotSensitive && workflow.currentSlotKey"
            class="action-card secure-card"
          >
            <div class="action-card-title">{{ t('chat.secureInputTitle') }}</div>
            <div class="secure-row">
              <a-input-password
                v-model="secureSlotInput"
                :placeholder="
                  t('chat.secureInputPlaceholder', {
                    label: workflow.currentSlotLabel || workflow.currentSlotKey
                  })
                "
                allow-clear
                @press-enter="handleSecureSubmit"
              />
              <a-button
                type="primary"
                :loading="busy"
                @click="handleSecureSubmit"
              >
                {{ t('chat.secureSubmit') }}
              </a-button>
            </div>
          </div>

          <WorkflowConfirmCard
            v-if="workflow && workflow.status === 'WAITING_CONFIRM' && workflow.pendingConfirmation"
            :confirmation="workflow.pendingConfirmation"
            :busy="busy"
            @confirm="handleConfirmExecution"
            @cancel="handleCancelWorkflow"
            @edit-slot="handleReopenSlot"
          />
        </div>

        <div class="composer">
          <a-button
            :type="voiceRecorder.recording.value ? 'primary' : 'outline'"
            :status="voiceRecorder.recording.value ? 'danger' : 'normal'"
            :loading="voiceRecorder.transcribing.value"
            :disabled="busy"
            @click="handleToggleVoiceInput"
          >
            <template v-if="voiceRecorder.transcribing.value">
              {{ t('chat.transcribing') }}
            </template>
            <template v-else-if="voiceRecorder.recording.value">
              {{ t('chat.stopVoiceInput', { sec: voiceRecorder.durationSec.value }) }}
            </template>
            <template v-else>
              {{ t('chat.startVoiceInput') }}
            </template>
          </a-button>
          <a-textarea
            v-model="draftMessage"
            :auto-size="{ minRows: 2, maxRows: 4 }"
            :placeholder="t('chat.inputPlaceholder')"
            :disabled="busy || voiceRecorder.recording.value"
            @keydown.enter.exact.prevent="handleSend"
          />
          <a-button
            type="primary"
            :loading="busy"
            :disabled="!draftMessage.trim() || voiceRecorder.recording.value"
            @click="handleSend"
          >
            {{ busy ? t('chat.sending') : t('chat.send') }}
          </a-button>
        </div>
      </section>
    </div>
  </PageContainer>
</template>

<script setup lang="ts">
import { Message } from '@arco-design/web-vue'
import { computed, nextTick, onMounted, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { WorkflowConfirmCard, WorkflowStepTimeline, WorkflowWidgetCard } from '@baosys/common-ui/ai'
import { PageContainer, PageHeader } from '@baosys/common-ui/components'
import { formatErrorMessage } from '@baosys/common-ui/i18n'
import {
  cancelWorkflow,
  confirmWorkflowExecution,
  deleteChatSession,
  getChatSession,
  listChatSessions,
  reopenSlotForEdit,
  streamChatTurn,
  submitSecureSlot,
  submitWidgetInput
} from '@/api/chat'
import { getVoiceCapabilities, type VoiceCapabilities } from '@/api/voice'
import { useLatestRequest } from '@/composables/useLatestRequest'
import { useVoicePlayer } from '@/composables/useVoicePlayer'
import { useVoiceRecorder } from '@/composables/useVoiceRecorder'
import type {
  ChatMessageItem,
  ChatTurnResponse,
  ConversationSummary,
  SubmitWidgetInputPayload,
  WorkflowSlotState,
  WorkflowStateView,
  WorkflowStepExecutionView
} from '@/types/chat'
import type { KnowledgeCitation } from '@/types/knowledge'
import { RequestError } from '@/utils/request'

const { t } = useI18n()
const latest = useLatestRequest()
const voiceRecorder = useVoiceRecorder()
const voicePlayer = useVoicePlayer()
const voiceCaps = ref<VoiceCapabilities | null>(null)
const autoSpeak = ref(true)

const sourceSystemCode = ref('MGR')
const sessions = ref<ConversationSummary[]>([])
const loadingSessions = ref(false)
const activeSessionUuid = ref<string | null>(null)
const messages = ref<ChatMessageItem[]>([])
const workflow = ref<WorkflowStateView | null>(null)
const draftMessage = ref('')
const secureSlotInput = ref('')
const busy = ref(false)
const streamingStage = ref('')
const messageListRef = ref<HTMLElement | null>(null)

let localMsgSeq = -1

const quickPrompts = computed(() => [
  t('chat.quickPrompt1'),
  t('chat.quickPrompt2'),
  t('chat.quickPrompt3'),
  t('chat.quickPrompt4')
])

const formatActionError = (error: unknown): string => {
  const base = formatErrorMessage(error, t, t('common.serviceUnavailable'))
  if (error instanceof RequestError && error.traceId) {
    return `${base} (${t('common.traceIdLabel')}: ${error.traceId})`
  }
  return base
}

const slotTagColor = (slot: WorkflowSlotState): string => {
  if (slot.filled) return 'green'
  if (workflow.value?.currentSlotKey === slot.slotKey) return 'arcoblue'
  return slot.required ? 'orange' : 'gray'
}

const resolveMessageSteps = (msg: ChatMessageItem): WorkflowStepExecutionView[] => {
  if (msg.stepResults && msg.stepResults.length > 0) {
    return msg.stepResults
  }
  const fromMeta = msg.metadata?.stepResults
  return Array.isArray(fromMeta) ? (fromMeta as WorkflowStepExecutionView[]) : []
}

const resolveMessageCitations = (msg: ChatMessageItem): KnowledgeCitation[] => {
  if (msg.citations && msg.citations.length > 0) {
    return msg.citations
  }
  const fromMeta = msg.metadata?.citations
  return Array.isArray(fromMeta) ? (fromMeta as KnowledgeCitation[]) : []
}

const scrollToBottom = async (): Promise<void> => {
  await nextTick()
  if (messageListRef.value) {
    messageListRef.value.scrollTop = messageListRef.value.scrollHeight
  }
}

const loadSessions = async (): Promise<void> => {
  loadingSessions.value = true
  try {
    const list = await listChatSessions(30)
    if (latest.isAlive()) sessions.value = list
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) loadingSessions.value = false
  }
}

const selectSession = async (sessionUuid: string): Promise<void> => {
  const reqId = latest.begin()
  try {
    const detail = await getChatSession(sessionUuid)
    if (!latest.isCurrent(reqId)) return
    activeSessionUuid.value = detail.sessionUuid
    sourceSystemCode.value = detail.sourceSystemCode || 'MGR'
    workflow.value = detail.workflow
    messages.value = detail.messages
    await scrollToBottom()
  } catch (error) {
    if (latest.isCurrent(reqId)) Message.error(formatActionError(error))
  }
}

const startNewSession = (): void => {
  activeSessionUuid.value = null
  messages.value = []
  workflow.value = null
  secureSlotInput.value = ''
}

const handleDeleteSession = async (sessionUuid: string): Promise<void> => {
  try {
    await deleteChatSession(sessionUuid)
    if (!latest.isAlive()) return
    if (activeSessionUuid.value === sessionUuid) {
      startNewSession()
    }
    void loadSessions()
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const speakReply = (text: string): void => {
  if (!text.trim()) return
  void voicePlayer.speak(text, {
    mode: voiceCaps.value?.ttsMode ?? 'BROWSER'
  })
}

const loadVoiceCaps = async (): Promise<void> => {
  try {
    const caps = await getVoiceCapabilities()
    if (latest.isAlive()) voiceCaps.value = caps
  } catch {
    // Non-fatal: fallback to browser native voice.
  }
}

const appendTurnResponse = async (response: ChatTurnResponse): Promise<void> => {
  activeSessionUuid.value = response.sessionUuid
  workflow.value = response.workflow
  messages.value.push({
    id: localMsgSeq--,
    role: 'ASSISTANT',
    inputMode: 'TEXT',
    content: response.replyText,
    metadata: {},
    createdAt: new Date().toISOString(),
    extractedData: response.extractedData,
    auditId: response.auditId,
    executionHttpStatus: response.executionHttpStatus,
    executionSuccess: response.executionSuccess,
    stepResults: response.stepResults
  })
  await scrollToBottom()
  if (autoSpeak.value && response.replyText) {
    speakReply(response.replyText)
  }
  void loadSessions()
}

const sendText = async (text: string, inputMode: 'TEXT' | 'VOICE' = 'TEXT'): Promise<void> => {
  const trimmed = text.trim()
  if (!trimmed || busy.value) return

  voicePlayer.stop()
  const maskLocally = workflow.value?.currentSlotSensitive === true
  messages.value.push({
    id: localMsgSeq--,
    role: 'USER',
    inputMode,
    content: maskLocally ? '******' : trimmed,
    metadata: {},
    createdAt: new Date().toISOString()
  })
  draftMessage.value = ''
  await scrollToBottom()

  busy.value = true
  streamingStage.value = ''
  const placeholderId = localMsgSeq--
  const placeholderMsg: ChatMessageItem = {
    id: placeholderId,
    role: 'ASSISTANT',
    inputMode: 'TEXT',
    content: '',
    metadata: {},
    createdAt: new Date().toISOString()
  }
  messages.value.push(placeholderMsg)
  await scrollToBottom()

  try {
    const res = await streamChatTurn(
      {
        sessionUuid: activeSessionUuid.value ?? undefined,
        sourceSystemCode: sourceSystemCode.value,
        message: trimmed,
        inputMode,
        voiceReply: autoSpeak.value,
        pageContext: {
          systemCode: sourceSystemCode.value,
          path: typeof window !== 'undefined' ? window.location.pathname : '',
          title: typeof document !== 'undefined' ? document.title : ''
        }
      },
      {
        onStatus: (stage) => {
          if (!latest.isAlive()) return
          if (stage === 'routing') {
            streamingStage.value = '正在分析意图...'
          } else if (stage === 'retrieving_kb') {
            streamingStage.value = '正在检索企业知识库...'
          } else {
            streamingStage.value = '正在思考...'
          }
        },
        onNodeEvent: (evt) => {
          if (!latest.isAlive()) return
          if (evt.label) {
            streamingStage.value = evt.label
          }
        },
        onCitations: (citations) => {
          if (!latest.isAlive()) return
          const target = messages.value.find((m) => m.id === placeholderId)
          if (target) {
            target.citations = citations
          }
        },
        onDelta: (piece) => {
          if (!latest.isAlive()) return
          const target = messages.value.find((m) => m.id === placeholderId)
          if (target) {
            target.content += piece
            void scrollToBottom()
          }
        }
      }
    )
    if (!latest.isAlive()) return
    activeSessionUuid.value = res.sessionUuid
    workflow.value = res.workflow
    const target = messages.value.find((m) => m.id === placeholderId)
    if (target) {
      target.content = res.replyText
      target.extractedData = res.extractedData
      target.auditId = res.auditId
      target.executionHttpStatus = res.executionHttpStatus
      target.executionSuccess = res.executionSuccess
      target.stepResults = res.stepResults
      if (res.citations && res.citations.length > 0) {
        target.citations = res.citations
      }
    }
    await scrollToBottom()
    if (autoSpeak.value && res.replyText) {
      speakReply(res.replyText)
    }
    void loadSessions()
  } catch (error) {
    messages.value = messages.value.filter((m) => m.id !== placeholderId)
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) {
      busy.value = false
      streamingStage.value = ''
    }
  }
}

const handleToggleVoiceInput = async (): Promise<void> => {
  if (voiceRecorder.recording.value) {
    try {
      const recognized = await voiceRecorder.stopRecording()
      if (!latest.isAlive()) return
      if (!recognized.trim()) {
        Message.info(t('chat.voiceEmptyHint'))
        return
      }
      await sendText(recognized, 'VOICE')
    } catch (error) {
      if (latest.isAlive()) Message.error(formatActionError(error))
    }
    return
  }

  voicePlayer.stop()
  try {
    await voiceRecorder.startRecording(voiceCaps.value?.asrMode ?? 'BROWSER')
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  }
}

const handleSend = (): void => {
  void sendText(draftMessage.value)
}

const sendQuickPrompt = (text: string): void => {
  void sendText(text)
}

const handleSecureSubmit = async (): Promise<void> => {
  if (!activeSessionUuid.value || !workflow.value?.currentSlotKey) return
  const val = secureSlotInput.value
  if (!val.trim() || busy.value) return

  const label = workflow.value.currentSlotLabel || workflow.value.currentSlotKey
  messages.value.push({
    id: localMsgSeq--,
    role: 'USER',
    inputMode: 'TEXT',
    content: `已安全录入「${label}」：******`,
    metadata: {},
    createdAt: new Date().toISOString()
  })
  secureSlotInput.value = ''
  await scrollToBottom()

  busy.value = true
  try {
    const res = await submitSecureSlot(activeSessionUuid.value, workflow.value.currentSlotKey, val)
    if (!latest.isAlive()) return
    await appendTurnResponse(res)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) busy.value = false
  }
}

const formatWidgetPreview = (payload: SubmitWidgetInputPayload): string => {
  const parts: string[] = []
  for (const [k, v] of Object.entries(payload.values || {})) {
    const label = workflow.value?.slots.find((s) => s.slotKey === k)?.label || k
    if (Array.isArray(v)) {
      parts.push(`${label}=${v.length <= 3 ? v.join(', ') : `${v.length} 项`}`)
    } else if (typeof v === 'boolean') {
      parts.push(`${label}=${v ? '是' : '否'}`)
    } else {
      parts.push(`${label}=${String(v)}`)
    }
  }
  for (const k of Object.keys(payload.sensitiveValues || {})) {
    const label = workflow.value?.slots.find((s) => s.slotKey === k)?.label || k
    parts.push(`${label}=******`)
  }
  return parts.length > 0 ? `已通过交互小组件录入：${parts.join('，')}` : '已提交参数'
}

const handleWidgetSubmit = async (payload: SubmitWidgetInputPayload): Promise<void> => {
  if (!activeSessionUuid.value || busy.value) return
  voicePlayer.stop()
  messages.value.push({
    id: localMsgSeq--,
    role: 'USER',
    inputMode: 'TEXT',
    content: formatWidgetPreview(payload),
    metadata: {},
    createdAt: new Date().toISOString()
  })
  await scrollToBottom()

  busy.value = true
  try {
    const res = await submitWidgetInput(activeSessionUuid.value, payload)
    if (!latest.isAlive()) return
    await appendTurnResponse(res)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) busy.value = false
  }
}

const handleReopenSlot = async (slotKey: string): Promise<void> => {
  if (!activeSessionUuid.value || busy.value) return
  busy.value = true
  try {
    const res = await reopenSlotForEdit(activeSessionUuid.value, slotKey)
    if (!latest.isAlive()) return
    await appendTurnResponse(res)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) busy.value = false
  }
}

const handleConfirmExecution = async (): Promise<void> => {
  if (!activeSessionUuid.value || busy.value) return
  messages.value.push({
    id: localMsgSeq--,
    role: 'USER',
    inputMode: 'TEXT',
    content: t('chat.confirmExecute'),
    metadata: {},
    createdAt: new Date().toISOString()
  })
  await scrollToBottom()

  busy.value = true
  try {
    const res = await confirmWorkflowExecution(activeSessionUuid.value)
    if (!latest.isAlive()) return
    await appendTurnResponse(res)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) busy.value = false
  }
}

const handleCancelWorkflow = async (): Promise<void> => {
  if (!activeSessionUuid.value || busy.value) return
  busy.value = true
  try {
    const res = await cancelWorkflow(activeSessionUuid.value)
    if (!latest.isAlive()) return
    secureSlotInput.value = ''
    await appendTurnResponse(res)
  } catch (error) {
    if (latest.isAlive()) Message.error(formatActionError(error))
  } finally {
    if (latest.isAlive()) busy.value = false
  }
}

onMounted(() => {
  void loadSessions()
  void loadVoiceCaps()
})
</script>

<style scoped>
.chat-shell {
  display: grid;
  grid-template-columns: 260px 1fr;
  gap: 16px;
  height: calc(100vh - 210px);
  min-height: 520px;
}

.session-sidebar {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  background-color: var(--color-bg-2);
  overflow: hidden;
}

.sidebar-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 14px;
  border-bottom: 1px solid var(--color-border-2);
  font-weight: 600;
}

.sidebar-empty {
  padding: 24px 14px;
  text-align: center;
  color: var(--color-text-3);
  font-size: 13px;
}

.session-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.session-item {
  padding: 10px;
  border-radius: 6px;
  cursor: pointer;
  margin-bottom: 6px;
  border: 1px solid transparent;
}

.session-item:hover {
  background-color: var(--color-fill-2);
}

.session-item.active {
  background-color: var(--color-fill-2);
  border-color: rgb(var(--primary-6));
}

.session-title {
  font-size: 13px;
  font-weight: 500;
  margin-bottom: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.chat-main {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--color-border-2);
  border-radius: 8px;
  background-color: var(--color-bg-2);
  overflow: hidden;
}

.workflow-banner {
  padding: 10px 16px;
  border-bottom: 1px solid var(--color-border-2);
  background-color: var(--color-fill-1);
}

.workflow-banner-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}

.workflow-code {
  font-size: 12px;
  color: var(--color-text-3);
}

.workflow-steps-strip {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-bottom: 6px;
}

.slot-progress-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.message-area {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
}

.welcome-panel {
  max-width: 640px;
  margin: 40px auto;
  text-align: center;
  color: var(--color-text-2);
}

.welcome-panel h3 {
  margin-bottom: 8px;
  color: var(--color-text-1);
}

.quick-chips {
  margin-top: 16px;
  justify-content: center;
}

.msg-row {
  display: flex;
  margin-bottom: 14px;
}

.msg-user {
  justify-content: flex-end;
}

.msg-assistant {
  justify-content: flex-start;
}

.msg-bubble {
  max-width: 78%;
  padding: 10px 14px;
  border-radius: 10px;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.6;
}

.msg-user .msg-bubble {
  background-color: rgb(var(--primary-6));
  color: #fff;
}

.msg-assistant .msg-bubble {
  background-color: var(--color-fill-2);
  color: var(--color-text-1);
}

.msg-actions {
  margin-top: 4px;
  display: flex;
  justify-content: flex-end;
}

.streaming-stage {
  font-size: 13px;
  color: var(--color-text-3);
}

.citation-box {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background-color: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
  font-size: 12px;
}

.citation-summary {
  cursor: pointer;
  font-weight: 600;
  color: var(--color-text-2);
}

.citation-item {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--color-border-2);
}

.citation-head {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}

.citation-kb,
.citation-score {
  color: var(--color-text-3);
}

.citation-snippet {
  color: var(--color-text-2);
  line-height: 1.5;
}

.exec-card {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background-color: var(--color-bg-2);
  border: 1px solid var(--color-border-2);
}

.exec-card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  margin-bottom: 6px;
}

.audit-ref {
  font-size: 12px;
  color: var(--color-text-3);
}

.exec-json {
  margin: 0;
  font-size: 12px;
  max-height: 200px;
  overflow: auto;
}

.action-card {
  margin: 12px 0;
  padding: 12px 14px;
  border-radius: 8px;
  border: 1px solid var(--color-border-2);
  background-color: var(--color-fill-1);
}

.action-card-title {
  font-weight: 600;
  font-size: 13px;
  margin-bottom: 10px;
}

.secure-card {
  border-color: rgb(var(--warning-6));
}

.secure-row {
  display: flex;
  gap: 8px;
}

.confirm-card {
  border-color: rgb(var(--danger-6));
}

.confirm-params {
  margin: 0 0 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background-color: var(--color-bg-2);
  font-size: 12px;
}

.composer {
  display: flex;
  gap: 10px;
  align-items: flex-end;
  padding: 12px 16px;
  border-top: 1px solid var(--color-border-2);
}

@media (max-width: 900px) {
  .chat-shell {
    grid-template-columns: 1fr;
    height: auto;
  }

  .session-sidebar {
    max-height: 200px;
  }
}
</style>
