package baosys.ai.api.module.responses;

/**
 * 单轮对话 / 敏感槽位提交 / 确认执行后的统一返回载荷。
 */
public record ChatTurnResponse(
    String sessionUuid,
    String replyText,
    WorkflowStateView workflow,
    boolean executed,
    Boolean executionSuccess,
    Integer executionHttpStatus,
    Object extractedData,
    Long auditId,
    String llmModelUsed
) {}
