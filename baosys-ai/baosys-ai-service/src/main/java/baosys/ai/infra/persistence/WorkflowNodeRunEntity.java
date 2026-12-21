package baosys.ai.infra.persistence;

import java.time.OffsetDateTime;

/**
 * {@code ai_workflow_node_run} 工作流单节点执行轨迹表实体。
 */
public record WorkflowNodeRunEntity(
    long id,
    long runId,
    String nodeId,
    String nodeType,
    String nodeLabel,
    String status,
    String maskedOutputJson,
    String errorMessage,
    int latencyMs,
    OffsetDateTime executedAt
) {}
