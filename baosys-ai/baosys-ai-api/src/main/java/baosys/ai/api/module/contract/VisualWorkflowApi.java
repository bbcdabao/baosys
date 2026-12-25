package baosys.ai.api.module.contract;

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
import baosys.common.api.ApiResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 可视化 DAG 工作流编排、版本发布、回滚与沙箱调试契约。
 */
public interface VisualWorkflowApi {

    String PREFIX = "/v1/workflows";

    @GetMapping
    ApiResponse<List<WorkflowSummaryResponse>> listWorkflows(
        @RequestParam(name = "keyword", required = false) String keyword
    );

    @GetMapping("/{id}")
    ApiResponse<WorkflowDetailResponse> getWorkflow(@PathVariable("id") long id);

    @PostMapping
    ApiResponse<WorkflowDetailResponse> createWorkflow(
        @Valid @RequestBody CreateWorkflowRequest request
    );

    @PutMapping("/{id}")
    ApiResponse<WorkflowDetailResponse> updateWorkflowDraft(
        @PathVariable("id") long id,
        @Valid @RequestBody UpdateWorkflowDraftRequest request
    );

    @DeleteMapping("/{id}")
    ApiResponse<Void> deleteWorkflow(@PathVariable("id") long id);

    @PostMapping("/{id}/validate")
    ApiResponse<WorkflowValidationResponse> validateWorkflow(@PathVariable("id") long id);

    @PostMapping("/{id}/publish")
    ApiResponse<WorkflowVersionResponse> publishWorkflow(
        @PathVariable("id") long id,
        @Valid @RequestBody(required = false) PublishWorkflowRequest request
    );

    @GetMapping("/{id}/versions")
    ApiResponse<List<WorkflowVersionResponse>> listVersions(@PathVariable("id") long id);

    @PostMapping("/{id}/rollback")
    ApiResponse<WorkflowVersionResponse> rollbackWorkflow(
        @PathVariable("id") long id,
        @Valid @RequestBody RollbackWorkflowRequest request
    );

    @PostMapping("/{id}/dry-run")
    ApiResponse<WorkflowDryRunResponse> dryRunWorkflow(
        @PathVariable("id") long id,
        @Valid @RequestBody DryRunWorkflowRequest request
    );

    @PostMapping("/presets/import")
    ApiResponse<List<WorkflowSummaryResponse>> importPresetWorkflows();

    @PostMapping("/from-template/{templateId}")
    ApiResponse<WorkflowDetailResponse> createFromApiTemplate(
        @PathVariable("templateId") long templateId,
        @RequestParam(name = "autoPublish", defaultValue = "false") boolean autoPublish
    );

    @GetMapping("/runs")
    ApiResponse<List<WorkflowRunSummaryResponse>> listWorkflowRuns(
        @RequestParam(name = "workflowId", required = false) Long workflowId,
        @RequestParam(name = "workflowCode", required = false) String workflowCode,
        @RequestParam(name = "status", required = false) String status,
        @RequestParam(name = "dryRun", required = false) Boolean dryRun,
        @RequestParam(name = "limit", required = false) Integer limit
    );

    @GetMapping("/runs/{runId}")
    ApiResponse<WorkflowRunDetailResponse> getWorkflowRunDetail(@PathVariable("runId") long runId);
}
