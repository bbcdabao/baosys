package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 可视化工作流详情响应（含草稿 DSL 与当前生效暴露形态）。
 */
public record WorkflowDetailResponse(
    long id,
    String workflowCode,
    String name,
    String description,
    String targetSystemCode,
    WorkflowExposureMode exposureMode,
    String effectiveExposureMode,
    List<String> sampleUtterances,
    String requiredPermission,
    Map<String, Object> draftDsl,
    Integer publishedVersion,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
