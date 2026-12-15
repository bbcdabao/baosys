package baosys.ai.infra.model;

import java.util.List;

/**
 * 大语言模型对话补全请求。
 */
public record LlmChatRequest(
    List<LlmChatMessage> messages,
    boolean jsonMode,
    double temperature,
    int maxTokens
) {}
