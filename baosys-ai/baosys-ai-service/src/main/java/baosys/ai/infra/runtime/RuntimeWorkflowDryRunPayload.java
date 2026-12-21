package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 下发至 {@code baosys-ai-runtime} 的可视化工作流沙箱调试（Dry-Run）载荷。
 */
public record RuntimeWorkflowDryRunPayload(
    long workflowId,
    String workflowCode,
    int version,
    Map<String, Object> dsl,
    long accountId,
    List<String> permissions,
    String userQuery,
    Map<String, Object> inputs,
    boolean executeHttp,
    String bearerToken,
    RuntimeModelPayload primaryModel,
    RuntimeModelPayload fastModel,
    RuntimeModelPayload embeddingModel,
    RuntimeModelPayload rerankModel,
    List<RuntimeVisualWorkflowPayload> availableWorkflows
) {

    @Override
    public String toString() {
        return "RuntimeWorkflowDryRunPayload[workflowId=" + workflowId
            + ", workflowCode=" + workflowCode
            + ", version=" + version
            + ", bearerToken=***]";
    }
}
