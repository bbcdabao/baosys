package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import java.time.OffsetDateTime;

/**
 * {@code ai_workflow_version} 不可变发布版本快照表实体。
 */
public record VisualWorkflowVersionEntity(
    long id,
    long workflowId,
    int version,
    WorkflowVersionStatus status,
    String dslJson,
    String changeSummary,
    long publishedBy,
    OffsetDateTime publishedAt
) {}
