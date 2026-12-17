import { createVoicePlayer } from '@baosys/common-ui/ai'
import { synthesizeSpeech } from '@/api/voice'

export function useVoicePlayer() {
  return createVoicePlayer((text, options) =>
    synthesizeSpeech({
      text,
      ttsModelId: options.ttsModelId,
      voice: options.voice
    })
  )
}
