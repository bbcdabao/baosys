package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.KnowledgeDocumentStatus;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import java.time.OffsetDateTime;

/**
 * {@code ai_kb_document} 表实体。
 */
public record KnowledgeDocumentEntity(
    long id,
    long knowledgeBaseId,
    String title,
    String fileName,
    String mimeType,
    String contentSha256,
    long fileSizeBytes,
    String storagePath,
    String rawText,
    KnowledgeDocumentStatus status,
    String errorMessage,
    int chunkCount,
    KnowledgeVisibilityScope visibilityScope,
    String requiredPermission,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
