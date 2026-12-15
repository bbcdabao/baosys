package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.WorkflowStatus;
import java.time.OffsetDateTime;

/**
 * {@code ai_conversation} 表实体。
 */
public record ConversationEntity(
    long id,
    String sessionUuid,
    long accountId,
    String sourceSystemCode,
    String title,
    WorkflowStatus workflowStatus,
    Long activeTemplateId,
    String workflowStateJson,
    OffsetDateTime expiresAt,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
