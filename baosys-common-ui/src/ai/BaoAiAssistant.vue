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
              <div>{{ msg.content }}</div>
              <div
                v-if="msg.role === 'ASSISTANT'"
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

          <div
            v-if="workflow && workflow.currentSlotSensitive && workflow.currentSlotKey"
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

          <div
            v-if="workflow && workflow.status === 'WAITING_CONFIRM' && workflow.pendingConfirmation"
            class="bao-ai-card is-danger"
          >
            <div class="bao-ai-card-title">
              {{ labels.confirmTitle }} · {{ workflow.pendingConfirmation.templateName }}
            </div>
            <pre class="bao-ai-params">{{
              JSON.stringify(workflow.pendingConfirmation.maskedParams, null, 2)
            }}</pre>
            <ASpace>
              <AButton
                type="primary"
                status="warning"
                size="small"
                :loading="busy"
                @click="handleConfirm"
              >
                {{ labels.confirmExec }}
              </AButton>
              <AButton
                size="small"
                :disabled="busy"
                @click="handleCancelWorkflow"
              >
                {{ labels.cancel }}
              </AButton>
            </ASpace>
          </div>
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
import { computed, nextTick, onUnmounted, ref } from 'vue'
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
import { refreshLogin } from '../authCoordinator'
import { useLocale } from '../i18n'
import { createRequests, RequestError } from '../request'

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
  pendingConfirmation: {
    templateName: string
    maskedParams: Record<string, unknown>
  } | null
}

interface AssistantTurnResponse {
  sessionUuid: string
  replyText: string
  workflow: AssistantWorkflow
}

interface AssistantVoiceCaps {
  asrMode: 'SERVER' | 'BROWSER'
  ttsMode: 'SERVER' | 'BROWSER'
}

interface AssistantTtsResponse {
  useBrowserFallback: boolean
  spokenText: string
  audioBase64: string | null
  mimeType: string | null
}

interface AssistantMessage {
  id: number
  role: 'USER' | 'ASSISTANT'
  content: string
}

const props = withDefaults(
  defineProps<{
    sourceSystemCode: string
    aiApiPrefix?: string
    aiCsrfPath?: string
    authCsrfPath?: string
  }>(),
  {
    aiApiPrefix: '/api/baosys-ai/v1',
    aiCsrfPath: '/api/baosys-ai/csrf',
    authCsrfPath: '/api/baosys-manager/csrf'
  }
)

const authPrefix = '/api/baosys-manager/v1/browser-auth'
const aiRequests = createRequests({
  csrfPath: props.aiCsrfPath,
  authCsrfPath: props.authCsrfPath,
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
        emptyVoice: 'No speech detected'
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
        emptyVoice: '未识别到有效语音'
      }
)

const visible = ref(false)
const autoSpeak = ref(true)
const busy = ref(false)
const sessionUuid = ref<string | null>(null)
const workflow = ref<AssistantWorkflow | null>(null)
const messages = ref<AssistantMessage[]>([])
const draft = ref('')
const secureValue = ref('')
const listRef = ref<HTMLElement | null>(null)
const voiceCaps = ref<AssistantVoiceCaps>({ asrMode: 'BROWSER', ttsMode: 'BROWSER' })

const recording = ref(false)
const transcribing = ref(false)
const recordSec = ref(0)
const speaking = ref(false)

let seq = 1
let mediaStream: MediaStream | null = null
let mediaRecorder: MediaRecorder | null = null
let chunks: Blob[] = []
let timer: number | null = null
let audioEl: HTMLAudioElement | null = null
let audioUrl: string | null = null
let speakEpoch = 0
let capsLoaded = false

const scrollBottom = async (): Promise<void> => {
  await nextTick()
  if (listRef.value) listRef.value.scrollTop = listRef.value.scrollHeight
}

const stopSpeaking = (): void => {
  speakEpoch++
  if (audioEl) {
    audioEl.pause()
    audioEl.src = ''
    audioEl = null
  }
  if (audioUrl) {
    URL.revokeObjectURL(audioUrl)
    audioUrl = null
  }
  if ('speechSynthesis' in window) window.speechSynthesis.cancel()
  speaking.value = false
}

const speakWithBrowser = (text: string, epoch: number): Promise<void> =>
  new Promise((resolve) => {
    if (epoch !== speakEpoch || !('speechSynthesis' in window)) {
      resolve()
      return
    }
    const u = new SpeechSynthesisUtterance(text)
    u.lang = locale.value === 'en-US' ? 'en-US' : 'zh-CN'
    u.onend = () => resolve()
    u.onerror = () => resolve()
    window.speechSynthesis.speak(u)
  })

const speakText = async (text: string): Promise<void> => {
  stopSpeaking()
  const cleaned = text.replace(/```[\s\S]*?```/g, '').trim()
  if (!cleaned) return
  const epoch = speakEpoch
  speaking.value = true
  try {
    if (voiceCaps.value.ttsMode === 'BROWSER') {
      await speakWithBrowser(cleaned, epoch)
      return
    }
    const res = await aiRequests.post<AssistantTtsResponse, { text: string }>(
      `${props.aiApiPrefix}/voice/tts`,
      { text: cleaned },
      { timeout: 35_000 }
    )
    if (epoch !== speakEpoch) return
    if (res.useBrowserFallback || !res.audioBase64) {
      await speakWithBrowser(res.spokenText || cleaned, epoch)
      return
    }
    const bin = window.atob(res.audioBase64)
    const bytes = new Uint8Array(bin.length)
    for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i)
    audioUrl = URL.createObjectURL(new Blob([bytes], { type: res.mimeType || 'audio/wav' }))
    await new Promise<void>((resolve) => {
      if (epoch !== speakEpoch || !audioUrl) {
        resolve()
        return
      }
      audioEl = new Audio(audioUrl)
      audioEl.onended = () => resolve()
      audioEl.onerror = () => resolve()
      void audioEl.play().catch(() => resolve())
    })
  } catch {
    if (epoch === speakEpoch) await speakWithBrowser(cleaned, epoch)
  } finally {
    if (epoch === speakEpoch) speaking.value = false
  }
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
}

const resetSession = (): void => {
  stopSpeaking()
  sessionUuid.value = null
  workflow.value = null
  messages.value = []
  secureValue.value = ''
}

const reportError = (err: unknown): void => {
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
  messages.value.push({ id: seq++, role: 'ASSISTANT', content: res.replyText })
  await scrollBottom()
  if (autoSpeak.value && res.replyText) void speakText(res.replyText)
}

const sendMessage = async (text: string, inputMode: 'TEXT' | 'VOICE' = 'TEXT'): Promise<void> => {
  const trimmed = text.trim()
  if (!trimmed || busy.value) return
  stopSpeaking()
  const mask = workflow.value?.currentSlotSensitive === true
  messages.value.push({ id: seq++, role: 'USER', content: mask ? '******' : trimmed })
  draft.value = ''
  await scrollBottom()
  busy.value = true
  try {
    const res = await aiRequests.post<
      AssistantTurnResponse,
      {
        sessionUuid?: string
        sourceSystemCode: string
        message: string
        inputMode: 'TEXT' | 'VOICE'
      }
    >(
      `${props.aiApiPrefix}/chat/turns`,
      {
        sessionUuid: sessionUuid.value ?? undefined,
        sourceSystemCode: props.sourceSystemCode,
        message: trimmed,
        inputMode
      },
      { timeout: 60_000 }
    )
    await applyResponse(res)
  } catch (err) {
    reportError(err)
  } finally {
    busy.value = false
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

const encodeWav16k = async (blob: Blob): Promise<Blob> => {
  const ctx = new AudioContext()
  try {
    const decoded = await ctx.decodeAudioData((await blob.arrayBuffer()).slice(0))
    const ch = decoded.getChannelData(0)
    const rate = 16000
    const len = Math.max(1, Math.round((ch.length * rate) / decoded.sampleRate))
    const buf = new ArrayBuffer(44 + len * 2)
    const v = new DataView(buf)
    const ascii = (o: number, s: string) => {
      for (let i = 0; i < s.length; i++) v.setUint8(o + i, s.charCodeAt(i))
    }
    ascii(0, 'RIFF')
    v.setUint32(4, 36 + len * 2, true)
    ascii(8, 'WAVE')
    ascii(12, 'fmt ')
    v.setUint32(16, 16, true)
    v.setUint16(20, 1, true)
    v.setUint16(22, 1, true)
    v.setUint32(24, rate, true)
    v.setUint32(28, rate * 2, true)
    v.setUint16(32, 2, true)
    v.setUint16(34, 16, true)
    ascii(36, 'data')
    v.setUint32(40, len * 2, true)
    const ratio = ch.length / len
    for (let i = 0; i < len; i++) {
      const sample = Math.max(-1, Math.min(1, ch[Math.min(ch.length - 1, Math.floor(i * ratio))]))
      v.setInt16(44 + i * 2, sample < 0 ? sample * 0x8000 : sample * 0x7fff, true)
    }
    return new Blob([buf], { type: 'audio/wav' })
  } finally {
    await ctx.close()
  }
}

const cleanupRecorder = (): void => {
  if (timer !== null) {
    window.clearInterval(timer)
    timer = null
  }
  if (mediaStream) {
    mediaStream.getTracks().forEach((track) => track.stop())
    mediaStream = null
  }
  mediaRecorder = null
  chunks = []
}

const toggleVoice = async (): Promise<void> => {
  if (recording.value) {
    const rec = mediaRecorder
    if (!rec) {
      recording.value = false
      cleanupRecorder()
      return
    }
    const raw = await new Promise<Blob>((resolve) => {
      rec.onstop = () => resolve(new Blob(chunks, { type: rec.mimeType || 'audio/webm' }))
      rec.stop()
    })
    recording.value = false
    cleanupRecorder()
    if (raw.size === 0) return
    transcribing.value = true
    try {
      const wav = await encodeWav16k(raw)
      const fd = new FormData()
      fd.append('file', wav, 'voice.wav')
      fd.append('format', 'wav')
      const res = await aiRequests.post<{ text: string }, FormData>(
        `${props.aiApiPrefix}/voice/asr`,
        fd,
        { timeout: 45_000, headers: { 'Content-Type': undefined } }
      )
      if (!res.text.trim()) {
        Message.info(labels.value.emptyVoice)
        return
      }
      await sendMessage(res.text, 'VOICE')
    } catch (err) {
      reportError(err)
    } finally {
      transcribing.value = false
    }
    return
  }

  stopSpeaking()
  if (voiceCaps.value.asrMode === 'BROWSER') {
    const w = window as unknown as Record<string, unknown>
    const Ctor = (w.SpeechRecognition ?? w.webkitSpeechRecognition) as
      | (new () => {
          lang: string
          onresult: ((e: { results: ArrayLike<ArrayLike<{ transcript: string }>> }) => void) | null
          onerror: ((e: { error: string }) => void) | null
          start: () => void
        })
      | undefined
    if (!Ctor) {
      Message.warning('请配置云端 ASR 模型或使用支持语音识别的浏览器')
      return
    }
    const rec = new Ctor()
    rec.lang = locale.value === 'en-US' ? 'en-US' : 'zh-CN'
    rec.onresult = (e) => {
      const text = e.results[0]?.[0]?.transcript ?? ''
      if (text.trim()) void sendMessage(text, 'VOICE')
    }
    rec.onerror = (e) => Message.error(`Speech recognition error: ${e.error}`)
    rec.start()
    return
  }

  try {
    mediaStream = await navigator.mediaDevices.getUserMedia({ audio: true })
    chunks = []
    mediaRecorder = new MediaRecorder(mediaStream)
    mediaRecorder.ondataavailable = (e) => {
      if (e.data.size > 0) chunks.push(e.data)
    }
    mediaRecorder.start()
    recording.value = true
    recordSec.value = 0
    timer = window.setInterval(() => {
      recordSec.value++
    }, 1000)
  } catch (err) {
    reportError(err)
    cleanupRecorder()
  }
}

onUnmounted(() => {
  stopSpeaking()
  cleanupRecorder()
})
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
