import { onUnmounted, ref } from 'vue'
import { transcribeAudio } from '@/api/voice'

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

function getSpeechRecognitionCtor(): SpeechRecognitionCtor | null {
  const w = window as unknown as Record<string, unknown>
  const ctor = w.SpeechRecognition ?? w.webkitSpeechRecognition
  return typeof ctor === 'function' ? (ctor as SpeechRecognitionCtor) : null
}

/**
 * 将浏览器录制的音频 Blob 经原生 AudioContext 解码并重采样为 16kHz 16-bit 单声道标准 WAV，
 * 确保 100% 兼容阿里云百炼 qwen3-asr-flash 与 OpenAI Whisper。
 */
async function convertBlobToMonoWav(blob: Blob): Promise<Blob> {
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

function writeAscii(view: DataView, offset: number, value: string): void {
  for (let i = 0; i < value.length; i++) {
    view.setUint8(offset + i, value.charCodeAt(i))
  }
}

export function useVoiceRecorder() {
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
        throw new Error('当前浏览器不支持原生语音识别，请在模型中心配置阿里云 Qwen3 ASR 模型')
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
      const wavBlob = await convertBlobToMonoWav(rawBlob)
      const res = await transcribeAudio(wavBlob, 'wav')
      return res.text.trim()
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
