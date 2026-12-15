package baosys.ai.api.module.payloads;

/**
 * 多轮槽位引导工作流运行状态。
 */
public enum WorkflowStatus {
    IDLE,
    SLOT_COLLECTING,
    LOOKUP_DISAMBIGUATING,
    WAITING_CONFIRM,
    EXECUTING,
    COMPLETED,
    CANCELLED
}
