package baosys.ai.api.module.responses;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 工作流单次运行完整排错详情，包含脱敏输入输出与逐节点耗时瀑布轨迹。
 */
public record WorkflowRunDetailResponse(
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
    Map<String, Object> maskedInput,
    Map<String, Object> maskedOutput,
    String errorMessage,
    int latencyMs,
    OffsetDateTime startedAt,
    OffsetDateTime finishedAt,
    List<WorkflowNodeRunView> nodeRuns
) {

    /**
     * 单个节点的持久化执行轨迹快照。
     */
    public record WorkflowNodeRunView(
        long id,
        String nodeId,
        String nodeType,
        String nodeLabel,
        String status,
        Map<String, Object> maskedOutput,
        String errorMessage,
        int latencyMs,
        OffsetDateTime executedAt
    ) {}
}
