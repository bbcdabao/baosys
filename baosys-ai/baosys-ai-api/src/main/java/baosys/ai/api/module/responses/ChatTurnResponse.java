package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 单轮对话 / 敏感槽位提交 / 小组件提交 / 确认执行后的统一返回载荷。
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
    String llmModelUsed,
    List<WorkflowStepExecutionView> stepResults
) {
    public ChatTurnResponse(
        String sessionUuid,
        String replyText,
        WorkflowStateView workflow,
        boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        String llmModelUsed
    ) {
        this(
            sessionUuid,
            replyText,
            workflow,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            llmModelUsed,
            List.of()
        );
    }
}
