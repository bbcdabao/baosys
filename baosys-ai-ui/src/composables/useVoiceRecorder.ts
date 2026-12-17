import { createVoiceRecorder } from '@baosys/common-ui/ai'
import { transcribeAudio } from '@/api/voice'

export function useVoiceRecorder() {
  return createVoiceRecorder(async (wavBlob) => {
    const res = await transcribeAudio(wavBlob, 'wav')
    return res.text
  })
}
