package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 工作流不可变发布版本快照响应。
 */
public record WorkflowVersionResponse(
    long id,
    long workflowId,
    int version,
    WorkflowVersionStatus status,
    Map<String, Object> dsl,
    String changeSummary,
    long publishedBy,
    OffsetDateTime publishedAt
) {}
