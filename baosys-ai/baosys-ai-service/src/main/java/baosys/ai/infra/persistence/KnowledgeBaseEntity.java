package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import java.time.OffsetDateTime;

/**
 * {@code ai_knowledge_base} 表实体。
 */
public record KnowledgeBaseEntity(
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
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
