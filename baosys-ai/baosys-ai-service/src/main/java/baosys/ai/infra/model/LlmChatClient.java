package baosys.ai.infra.model;

/**
 * 大语言模型对话客户端接口。
 */
public interface LlmChatClient {

    LlmChatResult complete(ResolvedModel model, LlmChatRequest request);
}
