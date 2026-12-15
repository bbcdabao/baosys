package baosys.ai.infra.model;

/**
 * 大语言模型对话补全响应。
 */
public record LlmChatResult(
    String content,
    String modelUsed,
    Integer promptTokens,
    Integer completionTokens
) {}
