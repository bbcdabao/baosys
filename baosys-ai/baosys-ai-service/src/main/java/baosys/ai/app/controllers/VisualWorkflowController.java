package baosys.ai.app.controllers;

import baosys.ai.api.module.contract.VisualWorkflowApi;
import baosys.ai.api.module.payloads.CreateWorkflowRequest;
import baosys.ai.api.module.payloads.DryRunWorkflowRequest;
import baosys.ai.api.module.payloads.PublishWorkflowRequest;
import baosys.ai.api.module.payloads.RollbackWorkflowRequest;
import baosys.ai.api.module.payloads.UpdateWorkflowDraftRequest;
import baosys.ai.api.module.responses.WorkflowDetailResponse;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowRunDetailResponse;
import baosys.ai.api.module.responses.WorkflowRunSummaryResponse;
import baosys.ai.api.module.responses.WorkflowSummaryResponse;
import baosys.ai.api.module.responses.WorkflowValidationResponse;
import baosys.ai.api.module.responses.WorkflowVersionResponse;
import baosys.ai.app.services.VisualWorkflowAppService;
import baosys.ai.app.services.WorkflowRunAppService;
import baosys.common.api.ApiResponse;
import baosys.common.web.TraceIds;
import java.util.List;
import java.util.Set;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 可视化 DAG 工作流编排、发布、回滚与沙箱调试控制器。
 */
@RestController
@RequestMapping(VisualWorkflowApi.PREFIX)
public class VisualWorkflowController implements VisualWorkflowApi {

    private final VisualWorkflowAppService workflowService;
    private final WorkflowRunAppService workflowRunService;

    public VisualWorkflowController(
        VisualWorkflowAppService workflowService,
        WorkflowRunAppService workflowRunService
    ) {
        this.workflowService = workflowService;
        this.workflowRunService = workflowRunService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list')")
    public ApiResponse<List<WorkflowSummaryResponse>> listWorkflows(String keyword) {
        return ApiResponse.success(workflowService.listWorkflows(keyword), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list')")
    public ApiResponse<WorkflowDetailResponse> getWorkflow(long id) {
        return ApiResponse.success(workflowService.getWorkflow(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:create')")
    public ApiResponse<WorkflowDetailResponse> createWorkflow(CreateWorkflowRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(workflowService.createWorkflow(accountId, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:update')")
    public ApiResponse<WorkflowDetailResponse> updateWorkflowDraft(
        long id,
        UpdateWorkflowDraftRequest request
    ) {
        return ApiResponse.success(workflowService.updateWorkflowDraft(id, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:delete')")
    public ApiResponse<Void> deleteWorkflow(long id) {
        workflowService.deleteWorkflow(id);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list')")
    public ApiResponse<WorkflowValidationResponse> validateWorkflow(long id) {
        return ApiResponse.success(workflowService.validateWorkflow(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:publish')")
    public ApiResponse<WorkflowVersionResponse> publishWorkflow(
        long id,
        PublishWorkflowRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            workflowService.publishWorkflow(accountId, id, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list')")
    public ApiResponse<List<WorkflowVersionResponse>> listVersions(long id) {
        return ApiResponse.success(workflowService.listVersions(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:publish')")
    public ApiResponse<WorkflowVersionResponse> rollbackWorkflow(
        long id,
        RollbackWorkflowRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            workflowService.rollbackWorkflow(accountId, id, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:test')")
    public ApiResponse<WorkflowDryRunResponse> dryRunWorkflow(
        long id,
        DryRunWorkflowRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            workflowService.dryRunWorkflow(accountId, bearerToken, permissions, id, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:create') and hasAuthority('AI:workflow:publish')")
    public ApiResponse<List<WorkflowSummaryResponse>> importPresetWorkflows() {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            workflowService.importPresetWorkflows(accountId),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:create')")
    public ApiResponse<WorkflowDetailResponse> createFromApiTemplate(
        long templateId,
        boolean autoPublish
    ) {
        long accountId = CurrentAccount.requireAccountId();
        boolean allowPublish = autoPublish
            && CurrentAccount.currentPermissions().contains("AI:workflow:publish");
        return ApiResponse.success(
            workflowService.createFromApiTemplate(accountId, templateId, allowPublish),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list') or hasAuthority('AI:audit:list')")
    public ApiResponse<List<WorkflowRunSummaryResponse>> listWorkflowRuns(
        Long workflowId,
        String workflowCode,
        String status,
        Boolean dryRun,
        Integer limit
    ) {
        return ApiResponse.success(
            workflowRunService.listRuns(workflowId, workflowCode, status, dryRun, limit),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:workflow:list') or hasAuthority('AI:audit:list')")
    public ApiResponse<WorkflowRunDetailResponse> getWorkflowRunDetail(long runId) {
        return ApiResponse.success(
            workflowRunService.getRunDetail(runId),
            TraceIds.current()
        );
    }
}
