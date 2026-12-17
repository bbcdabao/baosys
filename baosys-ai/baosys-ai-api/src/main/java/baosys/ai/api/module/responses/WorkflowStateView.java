package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowStatus;
import java.util.List;

/**
 * 当前会话的工作流实时状态视图（含活跃交互小组件与多步流程步骤摘要）。
 */
public record WorkflowStateView(
    WorkflowStatus status,
    String templateCode,
    String templateName,
    String currentSlotKey,
    String currentSlotLabel,
    boolean currentSlotSensitive,
    List<WorkflowSlotState> slots,
    List<LookupCandidate> lookupCandidates,
    PendingConfirmation pendingConfirmation,
    WorkflowActiveWidget activeWidget,
    List<String> stepNames
) {
    public WorkflowStateView(
        WorkflowStatus status,
        String templateCode,
        String templateName,
        String currentSlotKey,
        String currentSlotLabel,
        boolean currentSlotSensitive,
        List<WorkflowSlotState> slots,
        List<LookupCandidate> lookupCandidates,
        PendingConfirmation pendingConfirmation
    ) {
        this(
            status,
            templateCode,
            templateName,
            currentSlotKey,
            currentSlotLabel,
            currentSlotSensitive,
            slots,
            lookupCandidates,
            pendingConfirmation,
            null,
            List.of()
        );
    }
}
