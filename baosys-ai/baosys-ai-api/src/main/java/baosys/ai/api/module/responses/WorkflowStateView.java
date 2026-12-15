package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.WorkflowStatus;
import java.util.List;

/**
 * 当前会话的工作流实时状态视图。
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
    PendingConfirmation pendingConfirmation
) {}
