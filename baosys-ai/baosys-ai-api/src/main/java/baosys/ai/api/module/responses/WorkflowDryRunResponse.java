package baosys.ai.api.module.responses;

import java.util.List;
import java.util.Map;

/**
 * 可视化工作流沙箱试运行（Dry-Run）结果，含会话标识、逐节点执行轨迹与脱敏输出预览。
 */
public record WorkflowDryRunResponse(
    boolean success,
    String engine,
    String dryRunId,
    boolean interrupted,
    String replyText,
    Map<String, Object> interruptPayload,
    List<WorkflowDryRunNodeTrace> nodeTraces,
    List<KnowledgeCitation> citations,
    String errorMessage,
    int totalLatencyMs
) {

    /**
     * 兼容不含 {@code dryRunId} 的旧构造签名。
     */
    public WorkflowDryRunResponse(
        boolean success,
        String engine,
        boolean interrupted,
        String replyText,
        Map<String, Object> interruptPayload,
        List<WorkflowDryRunNodeTrace> nodeTraces,
        List<KnowledgeCitation> citations,
        String errorMessage,
        int totalLatencyMs
    ) {
        this(
            success,
            engine,
            null,
            interrupted,
            replyText,
            interruptPayload,
            nodeTraces,
            citations,
            errorMessage,
            totalLatencyMs
        );
    }

    /**
     * 单个节点的沙箱调试执行轨迹。
     */
    public record WorkflowDryRunNodeTrace(
        String nodeId,
        String nodeType,
        String label,
        String state,
        int latencyMs,
        Map<String, Object> outputPreview,
        String errorMessage
    ) {}
}
