package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowStatus;
import java.time.OffsetDateTime;

/**
 * 会话列表摘要响应。
 */
public record ConversationSummaryResponse(
    String sessionUuid,
    String sourceSystemCode,
    String title,
    WorkflowStatus workflowStatus,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
