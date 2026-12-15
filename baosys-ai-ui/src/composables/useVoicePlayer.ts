import { onUnmounted, ref } from 'vue'
import { synthesizeSpeech, type TtsSynthesizeResult } from '@/api/voice'

function splitForSpeech(raw: string): string[] {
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
  const blob = new Blob([bytes], { type: mimeType || 'audio/wav' })
  return URL.createObjectURL(blob)
}

export function useVoicePlayer() {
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

  const speakWithBrowser = (text: string, epoch: number): Promise<void> =>
    new Promise<void>((resolve) => {
      if (epoch !== playbackEpoch || !('speechSynthesis' in window)) {
        resolve()
        return
      }
      const utterance = new SpeechSynthesisUtterance(text)
      utterance.lang = 'zh-CN'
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

  /**
   * 队列化分句播报：播放第 i 句的同时预取第 i+1 句云端音频，支持无缝降级为浏览器语音合成。
   */
  const speak = async (
    text: string,
    options: { mode?: 'SERVER' | 'BROWSER'; ttsModelId?: number; voice?: string } = {}
  ): Promise<void> => {
    stop()
    const segments = splitForSpeech(text)
    if (segments.length === 0) return

    const epoch = playbackEpoch
    speaking.value = true
    try {
      if (options.mode === 'BROWSER') {
        for (const seg of segments) {
          if (epoch !== playbackEpoch) break
          await speakWithBrowser(seg, epoch)
        }
        return
      }

      let nextPromise: Promise<TtsSynthesizeResult> | null = synthesizeSpeech({
        text: segments[0],
        ttsModelId: options.ttsModelId,
        voice: options.voice
      })

      for (let i = 0; i < segments.length; i++) {
        if (epoch !== playbackEpoch || !nextPromise) break
        const currentPromise = nextPromise
        nextPromise =
          i + 1 < segments.length
            ? synthesizeSpeech({
                text: segments[i + 1],
                ttsModelId: options.ttsModelId,
                voice: options.voice
              })
            : null

        try {
          const res = await currentPromise
          if (epoch !== playbackEpoch) break
          if (res.useBrowserFallback || !res.audioBase64) {
            await speakWithBrowser(res.spokenText || segments[i], epoch)
          } else {
            await playBase64Audio(res.audioBase64, res.mimeType || 'audio/wav', epoch)
          }
        } catch {
          if (epoch !== playbackEpoch) break
          await speakWithBrowser(segments[i], epoch)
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
