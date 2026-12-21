package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.KnowledgeDocumentStatus;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import java.time.OffsetDateTime;

/**
 * 知识库文档元数据与索引状态响应。
 */
public record KnowledgeDocumentResponse(
    long id,
    long knowledgeBaseId,
    String title,
    String fileName,
    String mimeType,
    long fileSizeBytes,
    KnowledgeDocumentStatus status,
    String errorMessage,
    int chunkCount,
    KnowledgeVisibilityScope visibilityScope,
    String requiredPermission,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
