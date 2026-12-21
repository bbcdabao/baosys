package baosys.ai.infra.runtime;

/**
 * 下发至 {@code baosys-ai-runtime} 的知识库文档解析、切片与向量化入库载荷。
 */
public record RuntimeKbIngestPayload(
    long knowledgeBaseId,
    long documentId,
    String title,
    String fileName,
    String mimeType,
    String rawText,
    String fileContentBase64,
    int chunkSize,
    int chunkOverlap,
    RuntimeModelPayload embeddingModel
) {

    @Override
    public String toString() {
        return "RuntimeKbIngestPayload[kbId=" + knowledgeBaseId
            + ", documentId=" + documentId
            + ", fileName=" + fileName + "]";
    }
}
