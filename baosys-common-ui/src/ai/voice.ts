import { onUnmounted, ref } from 'vue'

interface BrowserSpeechRecognitionEvent {
  results: {
    length: number
    [index: number]: {
      isFinal: boolean
      [altIndex: number]: { transcript: string }
    }
  }
}

interface BrowserSpeechRecognition {
  lang: string
  interimResults: boolean
  continuous: boolean
  onresult: ((event: BrowserSpeechRecognitionEvent) => void) | null
  onerror: ((event: { error: string }) => void) | null
  onend: (() => void) | null
  start: () => void
  stop: () => void
  abort: () => void
}

type SpeechRecognitionCtor = new () => BrowserSpeechRecognition

export interface VoiceTtsPayload {
  useBrowserFallback: boolean
  spokenText: string
  audioBase64: string | null
  mimeType: string | null
}

export interface VoiceSpeakOptions {
  mode?: 'SERVER' | 'BROWSER'
  ttsModelId?: number
  voice?: string
  lang?: string
}

function getSpeechRecognitionCtor(): SpeechRecognitionCtor | null {
  const w = window as unknown as Record<string, unknown>
  const ctor = w.SpeechRecognition ?? w.webkitSpeechRecognition
  return typeof ctor === 'function' ? (ctor as SpeechRecognitionCtor) : null
}

function writeAscii(view: DataView, offset: number, value: string): void {
  for (let i = 0; i < value.length; i++) {
    view.setUint8(offset + i, value.charCodeAt(i))
  }
}

function encodePcm16Wav(samples: Float32Array, sampleRate: number): Blob {
  const dataBytes = samples.length * 2
  const buffer = new ArrayBuffer(44 + dataBytes)
  const view = new DataView(buffer)

  writeAscii(view, 0, 'RIFF')
  view.setUint32(4, 36 + dataBytes, true)
  writeAscii(view, 8, 'WAVE')
  writeAscii(view, 12, 'fmt ')
  view.setUint32(16, 16, true)
  view.setUint16(20, 1, true)
  view.setUint16(22, 1, true)
  view.setUint32(24, sampleRate, true)
  view.setUint32(28, sampleRate * 2, true)
  view.setUint16(32, 2, true)
  view.setUint16(34, 16, true)
  writeAscii(view, 36, 'data')
  view.setUint32(40, dataBytes, true)

  let offset = 44
  for (let i = 0; i < samples.length; i++) {
    const clamped = Math.max(-1, Math.min(1, samples[i]))
    view.setInt16(offset, clamped < 0 ? clamped * 0x8000 : clamped * 0x7fff, true)
    offset += 2
  }
  return new Blob([buffer], { type: 'audio/wav' })
}

/**
 * 将浏览器录制的音频 Blob 解码并重采样为 16kHz 16-bit 单声道 WAV，
 * 兼容通义千问 ASR 与 OpenAI Whisper。
 */
export async function convertBlobToMonoWav16k(blob: Blob): Promise<Blob> {
  const arrayBuffer = await blob.arrayBuffer()
  const AudioCtx =
    window.AudioContext ||
    (window as unknown as { webkitAudioContext: typeof AudioContext }).webkitAudioContext
  const ctx = new AudioCtx()
  try {
    const decoded = await ctx.decodeAudioData(arrayBuffer.slice(0))
    const targetRate = 16000
    const channelData = decoded.getChannelData(0)
    const sampleCount = Math.max(
      1,
      Math.round((channelData.length * targetRate) / decoded.sampleRate)
    )
    const resampled = new Float32Array(sampleCount)
    const ratio = channelData.length / sampleCount
    for (let i = 0; i < sampleCount; i++) {
      const idx = Math.min(channelData.length - 1, Math.floor(i * ratio))
      resampled[i] = channelData[idx]
    }
    return encodePcm16Wav(resampled, targetRate)
  } finally {
    await ctx.close()
  }
}

export function splitTextForSpeech(raw: string): string[] {
  const cleaned = raw
    .replace(/```[\s\S]*?```/g, '，详细数据请查看屏幕展示。')
    .replace(/[`*_#]+/g, '')
    .replace(/\*{6}/g, '已隐藏')
    .trim()
  if (!cleaned) return []

  const segments: string[] = []
  let buffer = ''
  for (let i = 0; i < cleaned.length; i++) {
    const ch = cleaned[i]
    buffer += ch
    const isEnd =
      ch === '。' || ch === '！' || ch === '？' || ch === '\n' || ch === '!' || ch === '?'
    if (isEnd || buffer.length >= 200) {
      const trimmed = buffer.trim()
      if (trimmed) segments.push(trimmed)
      buffer = ''
    }
  }
  if (buffer.trim()) segments.push(buffer.trim())
  return segments
}

function base64ToAudioUrl(base64: string, mimeType: string): string {
  const binary = window.atob(base64)
  const bytes = new Uint8Array(binary.length)
  for (let i = 0; i < binary.length; i++) {
    bytes[i] = binary.charCodeAt(i)
  }
  return URL.createObjectURL(new Blob([bytes], { type: mimeType || 'audio/wav' }))
}

/**
 * 统一的浏览器录音与 ASR 转写状态机（支持云端 WAV 16k 与浏览器 Web Speech 双模式）。
 */
export function createVoiceRecorder(transcribeWav: (wavBlob: Blob) => Promise<string>) {
  const recording = ref(false)
  const transcribing = ref(false)
  const durationSec = ref(0)

  let mediaStream: MediaStream | null = null
  let mediaRecorder: MediaRecorder | null = null
  let recordedChunks: Blob[] = []
  let recognition: BrowserSpeechRecognition | null = null
  let browserTranscript = ''
  let timerId: number | null = null
  let activeMode: 'SERVER' | 'BROWSER' = 'SERVER'
  let resolveStop: ((text: string) => void) | null = null
  let rejectStop: ((err: Error) => void) | null = null

  const clearTimer = (): void => {
    if (timerId !== null) {
      window.clearInterval(timerId)
      timerId = null
    }
  }

  const releaseMedia = (): void => {
    clearTimer()
    if (mediaStream) {
      mediaStream.getTracks().forEach((track) => track.stop())
      mediaStream = null
    }
    mediaRecorder = null
    recordedChunks = []
  }

  const startTimer = (): void => {
    durationSec.value = 0
    clearTimer()
    timerId = window.setInterval(() => {
      durationSec.value++
    }, 1000)
  }

  const startRecording = async (mode: 'SERVER' | 'BROWSER', lang = 'zh-CN'): Promise<void> => {
    if (recording.value || transcribing.value) return
    activeMode = mode

    if (mode === 'BROWSER') {
      const Ctor = getSpeechRecognitionCtor()
      if (!Ctor) {
        throw new Error('当前浏览器不支持原生语音识别，请在模型中心配置云端 ASR 模型')
      }
      browserTranscript = ''
      const rec = new Ctor()
      rec.lang = lang
      rec.interimResults = false
      rec.continuous = true
      rec.onresult = (event) => {
        const parts: string[] = []
        for (let i = 0; i < event.results.length; i++) {
          const text = event.results[i]?.[0]?.transcript
          if (text) parts.push(text)
        }
        browserTranscript = parts.join('').trim()
      }
      rec.onerror = (event) => {
        recording.value = false
        clearTimer()
        if (rejectStop) {
          const fn = rejectStop
          resolveStop = null
          rejectStop = null
          fn(new Error(`浏览器语音识别失败: ${event.error}`))
        }
      }
      rec.onend = () => {
        recording.value = false
        clearTimer()
        if (resolveStop) {
          const fn = resolveStop
          resolveStop = null
          rejectStop = null
          fn(browserTranscript)
        }
      }
      recognition = rec
      recording.value = true
      startTimer()
      rec.start()
      return
    }

    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
      throw new Error('当前浏览器或非安全上下文不支持麦克风录音，请使用 localhost 或 HTTPS 访问')
    }
    mediaStream = await navigator.mediaDevices.getUserMedia({ audio: true })
    recordedChunks = []
    mediaRecorder = new MediaRecorder(mediaStream)
    mediaRecorder.ondataavailable = (event) => {
      if (event.data.size > 0) recordedChunks.push(event.data)
    }
    mediaRecorder.start()
    recording.value = true
    startTimer()
  }

  const stopRecording = async (): Promise<string> => {
    if (!recording.value) return ''

    if (activeMode === 'BROWSER' && recognition) {
      return new Promise<string>((resolve, reject) => {
        resolveStop = resolve
        rejectStop = reject
        recognition?.stop()
      })
    }

    const recorder = mediaRecorder
    if (!recorder) {
      releaseMedia()
      recording.value = false
      return ''
    }

    const rawBlob = await new Promise<Blob>((resolve) => {
      recorder.onstop = () => {
        resolve(new Blob(recordedChunks, { type: recorder.mimeType || 'audio/webm' }))
      }
      recorder.stop()
    })
    recording.value = false
    releaseMedia()

    if (rawBlob.size === 0) return ''
    transcribing.value = true
    try {
      const wavBlob = await convertBlobToMonoWav16k(rawBlob)
      return (await transcribeWav(wavBlob)).trim()
    } finally {
      transcribing.value = false
    }
  }

  const cancelRecording = (): void => {
    recording.value = false
    transcribing.value = false
    resolveStop = null
    rejectStop = null
    if (recognition) {
      recognition.abort()
      recognition = null
    }
    if (mediaRecorder && mediaRecorder.state !== 'inactive') {
      mediaRecorder.stop()
    }
    releaseMedia()
  }

  onUnmounted(cancelRecording)

  return {
    recording,
    transcribing,
    durationSec,
    startRecording,
    stopRecording,
    cancelRecording
  }
}

/**
 * 统一的队列化分句 TTS 播报器（播放第 i 句时预取第 i+1 句，异常自动降级浏览器语音）。
 */
export function createVoicePlayer(
  synthesize: (text: string, options: VoiceSpeakOptions) => Promise<VoiceTtsPayload>
) {
  const speaking = ref(false)
  let currentAudio: HTMLAudioElement | null = null
  let currentObjectUrl: string | null = null
  let playbackEpoch = 0

  const cleanupAudio = (): void => {
    if (currentAudio) {
      currentAudio.pause()
      currentAudio.src = ''
      currentAudio = null
    }
    if (currentObjectUrl) {
      URL.revokeObjectURL(currentObjectUrl)
      currentObjectUrl = null
    }
  }

  const stop = (): void => {
    playbackEpoch++
    cleanupAudio()
    if (typeof window !== 'undefined' && 'speechSynthesis' in window) {
      window.speechSynthesis.cancel()
    }
    speaking.value = false
  }

  const speakWithBrowser = (text: string, epoch: number, lang: string): Promise<void> =>
    new Promise<void>((resolve) => {
      if (epoch !== playbackEpoch || !('speechSynthesis' in window)) {
        resolve()
        return
      }
      const utterance = new SpeechSynthesisUtterance(text)
      utterance.lang = lang
      utterance.onend = () => resolve()
      utterance.onerror = () => resolve()
      window.speechSynthesis.speak(utterance)
    })

  const playBase64Audio = (base64: string, mimeType: string, epoch: number): Promise<void> =>
    new Promise<void>((resolve) => {
      if (epoch !== playbackEpoch) {
        resolve()
        return
      }
      cleanupAudio()
      const url = base64ToAudioUrl(base64, mimeType)
      currentObjectUrl = url
      const audio = new Audio(url)
      currentAudio = audio
      audio.onended = () => {
        cleanupAudio()
        resolve()
      }
      audio.onerror = () => {
        cleanupAudio()
        resolve()
      }
      void audio.play().catch(() => {
        cleanupAudio()
        resolve()
      })
    })

  const speak = async (text: string, options: VoiceSpeakOptions = {}): Promise<void> => {
    stop()
    const segments = splitTextForSpeech(text)
    if (segments.length === 0) return

    const lang = options.lang || 'zh-CN'
    const epoch = playbackEpoch
    speaking.value = true
    try {
      if (options.mode === 'BROWSER') {
        for (const seg of segments) {
          if (epoch !== playbackEpoch) break
          await speakWithBrowser(seg, epoch, lang)
        }
        return
      }

      let nextPromise: Promise<VoiceTtsPayload> | null = synthesize(segments[0], options)

      for (let i = 0; i < segments.length; i++) {
        if (epoch !== playbackEpoch || !nextPromise) break
        const currentPromise = nextPromise
        nextPromise = i + 1 < segments.length ? synthesize(segments[i + 1], options) : null

        try {
          const res = await currentPromise
          if (epoch !== playbackEpoch) break
          if (res.useBrowserFallback || !res.audioBase64) {
            await speakWithBrowser(res.spokenText || segments[i], epoch, lang)
          } else {
            await playBase64Audio(res.audioBase64, res.mimeType || 'audio/wav', epoch)
          }
        } catch {
          if (epoch !== playbackEpoch) break
          await speakWithBrowser(segments[i], epoch, lang)
        }
      }
    } finally {
      if (epoch === playbackEpoch) {
        speaking.value = false
      }
    }
  }

  onUnmounted(stop)

  return {
    speaking,
    speak,
    stop
  }
}
