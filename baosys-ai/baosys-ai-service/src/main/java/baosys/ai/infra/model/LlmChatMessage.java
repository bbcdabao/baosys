package baosys.ai.infra.model;

/**
 * 标准化大语言模型对话消息。
 */
public record LlmChatMessage(
    String role,
    String content
) {}
