package baosys.ai.api.module.responses;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 知识库文档切片预览响应。
 */
public record KnowledgeChunkResponse(
    long id,
    long knowledgeBaseId,
    long documentId,
    int chunkIndex,
    String sectionTitle,
    String content,
    int tokenEstimate,
    Integer embeddingDim,
    Map<String, Object> metadata,
    OffsetDateTime createdAt
) {}
