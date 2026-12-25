package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 下发至 {@code baosys-ai-runtime} 的可视化工作流沙箱调试（Dry-Run）载荷，支持断点恢复。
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
    List<RuntimeVisualWorkflowPayload> availableWorkflows,
    String dryRunId,
    String resumeAction,
    String resumeMessage,
    String resumeSlotKey,
    String resumeVaultTicket,
    Map<String, Object> resumeValues,
    Map<String, String> resumeSensitiveTickets
) {

    /**
     * 兼容首次执行构造签名。
     */
    public RuntimeWorkflowDryRunPayload(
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
        this(
            workflowId,
            workflowCode,
            version,
            dsl,
            accountId,
            permissions,
            userQuery,
            inputs,
            executeHttp,
            bearerToken,
            primaryModel,
            fastModel,
            embeddingModel,
            rerankModel,
            availableWorkflows,
            null,
            null,
            null,
            null,
            null,
            Map.of(),
            Map.of()
        );
    }

    @Override
    public String toString() {
        return "RuntimeWorkflowDryRunPayload[workflowId=" + workflowId
            + ", workflowCode=" + workflowCode
            + ", version=" + version
            + ", dryRunId=" + dryRunId
            + ", resumeAction=" + resumeAction
            + ", bearerToken=***]";
    }
}
