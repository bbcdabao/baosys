package baosys.ai.infra.runtime;

/**
 * {@code baosys-ai-runtime} 返回的文档摄取结果。
 */
public record RuntimeKbIngestResult(
    long documentId,
    String status,
    int chunkCount,
    Integer embeddingDim,
    String errorMessage
) {}
