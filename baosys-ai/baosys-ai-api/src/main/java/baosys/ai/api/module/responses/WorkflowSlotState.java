package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.SlotValueType;

/**
 * 单个参数槽位的采集进度视图（敏感槽位永远仅返回脱敏占位）。
 */
public record WorkflowSlotState(
    String slotKey,
    String label,
    SlotValueType valueType,
    boolean required,
    boolean sensitive,
    boolean filled,
    String displayValue,
    String promptQuestion
) {}
