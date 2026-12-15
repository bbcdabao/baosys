package baosys.ai.api.module.responses;

/**
 * 语音识别（ASR）转写响应。
 */
public record AsrTranscribeResponse(
    String text,
    String modelUsed,
    int latencyMs
) {}
