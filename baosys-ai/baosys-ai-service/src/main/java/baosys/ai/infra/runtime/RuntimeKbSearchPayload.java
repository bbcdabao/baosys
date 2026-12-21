package baosys.ai.infra.runtime;

import java.util.List;

/**
 * 下发至 {@code baosys-ai-runtime} 的权限隔离知识库混合检索请求载荷。
 */
public record RuntimeKbSearchPayload(
    String query,
    long accountId,
    List<String> permissions,
    List<Long> knowledgeBaseIds,
    int topK,
    boolean useRerank,
    RuntimeModelPayload embeddingModel,
    RuntimeModelPayload rerankModel
) {}
