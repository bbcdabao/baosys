package baosys.ai.infra.persistence;

import java.time.OffsetDateTime;

/**
 * {@code ai_workflow_run} 工作流运行主表实体。
 */
public record WorkflowRunEntity(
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
    String maskedInputJson,
    String maskedOutputJson,
    String errorMessage,
    int latencyMs,
    OffsetDateTime startedAt,
    OffsetDateTime finishedAt
) {}
