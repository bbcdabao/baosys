package baosys.ai.api.module.responses;

/**
 * 语音合成（TTS）响应，返回可直接供浏览器播放的 Base64 音频与 MIME 类型。
 */
public record TtsSynthesizeResponse(
    boolean useBrowserFallback,
    String spokenText,
    String audioBase64,
    String mimeType,
    String modelUsed,
    String voiceUsed,
    int latencyMs
) {}
