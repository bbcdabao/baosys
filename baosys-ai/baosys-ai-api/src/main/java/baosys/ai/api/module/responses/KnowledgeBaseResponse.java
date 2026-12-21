package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import java.time.OffsetDateTime;

/**
 * 企业知识库详情响应。
 */
public record KnowledgeBaseResponse(
    long id,
    String kbCode,
    String name,
    String description,
    Long embeddingModelId,
    Long rerankModelId,
    Integer embeddingDim,
    int chunkSize,
    int chunkOverlap,
    KnowledgeVisibilityScope visibilityScope,
    String requiredPermission,
    boolean enabled,
    long documentCount,
    long chunkCount,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
