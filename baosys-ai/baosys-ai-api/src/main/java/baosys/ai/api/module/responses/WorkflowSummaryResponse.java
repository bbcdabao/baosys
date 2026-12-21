package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 可视化工作流列表摘要响应。
 */
public record WorkflowSummaryResponse(
    long id,
    String workflowCode,
    String name,
    String description,
    String targetSystemCode,
    WorkflowExposureMode exposureMode,
    String effectiveExposureMode,
    List<String> sampleUtterances,
    String requiredPermission,
    Integer publishedVersion,
    int nodeCount,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
