package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import java.time.OffsetDateTime;

/**
 * {@code ai_workflow} 表实体。
 */
public record VisualWorkflowEntity(
    long id,
    String workflowCode,
    String name,
    String description,
    String targetSystemCode,
    WorkflowExposureMode exposureMode,
    String sampleUtterancesJson,
    String requiredPermission,
    String draftDslJson,
    Integer publishedVersion,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
