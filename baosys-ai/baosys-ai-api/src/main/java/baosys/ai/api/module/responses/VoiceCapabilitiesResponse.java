package baosys.ai.api.module.responses;

/**
 * 当前平台语音能力状态（告知前端默认走云端模型还是浏览器原生兜底）。
 */
public record VoiceCapabilitiesResponse(
    boolean asrAvailable,
    String asrMode,
    String asrModelName,
    boolean ttsAvailable,
    String ttsMode,
    String ttsModelName,
    String defaultVoice
) {}
