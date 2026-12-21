package baosys.ai.infra.runtime;

import baosys.ai.api.module.responses.KnowledgeCitation;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowStateView;
import baosys.ai.api.module.responses.WorkflowStepExecutionView;
import java.util.List;
import java.util.Map;

/**
 * {@code baosys-ai-runtime} 返回的单轮执行完成摘要（同步接口、恢复接口与 SSE {@code done} 共享）。
 */
public record RuntimeTurnResult(
    String sessionUuid,
    String threadId,
    String replyText,
    String route,
    String llmModelUsed,
    List<Map<String, Object>> nodeTraces,
    Boolean interrupted,
    Long activeTemplateId,
    Long activeWorkflowId,
    Integer activeWorkflowVersion,
    WorkflowStateView workflow,
    Boolean executed,
    Boolean executionSuccess,
    Integer executionHttpStatus,
    Object extractedData,
    Long auditId,
    List<WorkflowStepExecutionView> stepResults,
    List<KnowledgeCitation> citations,
    List<WorkflowDryRunResponse.WorkflowDryRunNodeTrace> workflowNodeTraces,
    Map<String, Object> routerMeta
) {

    /**
     * 兼容 Phase 1 构造签名。
     */
    public RuntimeTurnResult(
        String sessionUuid,
        String threadId,
        String replyText,
        String route,
        String llmModelUsed,
        List<Map<String, Object>> nodeTraces
    ) {
        this(
            sessionUuid,
            threadId,
            replyText,
            route,
            llmModelUsed,
            nodeTraces,
            Boolean.FALSE,
            null,
            null,
            null,
            null,
            Boolean.FALSE,
            null,
            null,
            null,
            null,
            List.of(),
            List.of(),
            List.of(),
            null
        );
    }

    /**
     * 兼容 Phase 2 构造签名。
     */
    public RuntimeTurnResult(
        String sessionUuid,
        String threadId,
        String replyText,
        String route,
        String llmModelUsed,
        List<Map<String, Object>> nodeTraces,
        Boolean interrupted,
        Long activeTemplateId,
        WorkflowStateView workflow,
        Boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        List<WorkflowStepExecutionView> stepResults
    ) {
        this(
            sessionUuid,
            threadId,
            replyText,
            route,
            llmModelUsed,
            nodeTraces,
            interrupted,
            activeTemplateId,
            null,
            null,
            workflow,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            stepResults,
            List.of(),
            List.of(),
            null
        );
    }

    /**
     * 兼容 Phase 3 构造签名。
     */
    public RuntimeTurnResult(
        String sessionUuid,
        String threadId,
        String replyText,
        String route,
        String llmModelUsed,
        List<Map<String, Object>> nodeTraces,
        Boolean interrupted,
        Long activeTemplateId,
        WorkflowStateView workflow,
        Boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        List<WorkflowStepExecutionView> stepResults,
        List<KnowledgeCitation> citations
    ) {
        this(
            sessionUuid,
            threadId,
            replyText,
            route,
            llmModelUsed,
            nodeTraces,
            interrupted,
            activeTemplateId,
            null,
            null,
            workflow,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            stepResults,
            citations,
            List.of(),
            null
        );
    }

    /**
     * 兼容 Phase 4 构造签名。
     */
    public RuntimeTurnResult(
        String sessionUuid,
        String threadId,
        String replyText,
        String route,
        String llmModelUsed,
        List<Map<String, Object>> nodeTraces,
        Boolean interrupted,
        Long activeTemplateId,
        Long activeWorkflowId,
        Integer activeWorkflowVersion,
        WorkflowStateView workflow,
        Boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        List<WorkflowStepExecutionView> stepResults,
        List<KnowledgeCitation> citations
    ) {
        this(
            sessionUuid,
            threadId,
            replyText,
            route,
            llmModelUsed,
            nodeTraces,
            interrupted,
            activeTemplateId,
            activeWorkflowId,
            activeWorkflowVersion,
            workflow,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            stepResults,
            citations,
            List.of(),
            null
        );
    }

    public boolean isInterrupted() {
        return Boolean.TRUE.equals(interrupted);
    }

    public boolean isExecuted() {
        return Boolean.TRUE.equals(executed);
    }

    public List<Map<String, Object>> safeNodeTraces() {
        return nodeTraces == null ? List.of() : nodeTraces;
    }

    public List<WorkflowStepExecutionView> safeStepResults() {
        return stepResults == null ? List.of() : stepResults;
    }

    public List<KnowledgeCitation> safeCitations() {
        return citations == null ? List.of() : citations;
    }

    public List<WorkflowDryRunResponse.WorkflowDryRunNodeTrace> safeWorkflowNodeTraces() {
        return workflowNodeTraces == null ? List.of() : workflowNodeTraces;
    }
}
