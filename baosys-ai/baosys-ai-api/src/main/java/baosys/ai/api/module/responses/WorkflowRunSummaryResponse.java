package baosys.ai.api.module.responses;

import java.time.OffsetDateTime;

/**
 * 工作流单次运行轨迹列表摘要（用于可视化排错与执行审计）。
 */
public record WorkflowRunSummaryResponse(
    long id,
    String runUuid,
    Long workflowId,
    String workflowCode,
    int workflowVersion,
    long accountId,
    Long conversationId,
    String traceId,
    boolean dryRun,
    String status,
    String errorMessage,
    int latencyMs,
    OffsetDateTime startedAt,
    OffsetDateTime finishedAt
) {}
