import { AI_API_PREFIX } from '@/constants/api'
import { get, post } from '@/utils/request'

export interface VoiceCapabilities {
  asrAvailable: boolean
  asrMode: 'SERVER' | 'BROWSER'
  asrModelName: string
  ttsAvailable: boolean
  ttsMode: 'SERVER' | 'BROWSER'
  ttsModelName: string
  defaultVoice: string
}

export interface AsrTranscribeResult {
  text: string
  modelUsed: string
  latencyMs: number
}

export interface TtsSynthesizePayload {
  text: string
  ttsModelId?: number
  voice?: string
  languageType?: string
}

export interface TtsSynthesizeResult {
  useBrowserFallback: boolean
  spokenText: string
  audioBase64: string | null
  mimeType: string | null
  modelUsed: string | null
  voiceUsed: string | null
  latencyMs: number
}

export const getVoiceCapabilities = (): Promise<VoiceCapabilities> =>
  get(`${AI_API_PREFIX}/voice/capabilities`)

export const transcribeAudio = (
  blob: Blob,
  format = 'wav',
  asrModelId?: number
): Promise<AsrTranscribeResult> => {
  const formData = new FormData()
  formData.append('file', blob, `recording.${format}`)
  formData.append('format', format)
  if (asrModelId !== undefined) {
    formData.append('asrModelId', String(asrModelId))
  }
  return post(`${AI_API_PREFIX}/voice/asr`, formData, {
    timeout: 45_000,
    headers: { 'Content-Type': undefined }
  })
}

export const synthesizeSpeech = (payload: TtsSynthesizePayload): Promise<TtsSynthesizeResult> =>
  post(`${AI_API_PREFIX}/voice/tts`, payload, { timeout: 45_000 })
