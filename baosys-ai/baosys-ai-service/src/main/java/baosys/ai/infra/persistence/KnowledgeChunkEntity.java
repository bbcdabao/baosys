package baosys.ai.infra.persistence;

import java.time.OffsetDateTime;

/**
 * {@code ai_kb_chunk} 表实体。
 */
public record KnowledgeChunkEntity(
    long id,
    long knowledgeBaseId,
    long documentId,
    int chunkIndex,
    String sectionTitle,
    String content,
    int tokenEstimate,
    String metadataJson,
    Integer embeddingDim,
    OffsetDateTime createdAt
) {}
