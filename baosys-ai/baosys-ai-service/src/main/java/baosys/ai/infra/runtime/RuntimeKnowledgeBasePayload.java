package baosys.ai.infra.runtime;

/**
 * 经权限前置过滤后下发至 {@code baosys-ai-runtime} 的可见知识库目录项。
 */
public record RuntimeKnowledgeBasePayload(
    long id,
    String kbCode,
    String name,
    String description
) {}
