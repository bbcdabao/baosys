package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.CreateApiTemplateRequest;
import baosys.ai.api.module.payloads.DryRunTemplateRequest;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SetTemplateEnabledRequest;
import baosys.ai.api.module.payloads.UpdateApiTemplateRequest;
import baosys.ai.api.module.responses.ApiTemplateDetailResponse;
import baosys.ai.api.module.responses.ApiTemplateSummaryResponse;
import baosys.ai.api.module.responses.DryRunTemplateResponse;
import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * 接口调用模板与工作流配置管理契约。
 */
public interface ApiTemplateApi {

    String PREFIX = "/v1/templates";

    @GetMapping
    ApiResponse<PageResponse<ApiTemplateSummaryResponse>> list(
        @RequestParam(name = "targetSystemCode", required = false) String targetSystemCode,
        @RequestParam(name = "riskLevel", required = false) RiskLevel riskLevel,
        @RequestParam(name = "enabled", required = false) Boolean enabled,
        @RequestParam(name = "keyword", required = false) String keyword,
        @Min(0) @RequestParam(name = "page", defaultValue = "0") int page,
        @Min(1) @Max(200) @RequestParam(name = "size", defaultValue = "20") int size
    );

    @GetMapping("/{id}")
    ApiResponse<ApiTemplateDetailResponse> getById(@PathVariable("id") long id);

    @PostMapping
    ApiResponse<ApiTemplateDetailResponse> create(@Valid @RequestBody CreateApiTemplateRequest request);

    @PutMapping("/{id}")
    ApiResponse<ApiTemplateDetailResponse> update(
        @PathVariable("id") long id,
        @Valid @RequestBody UpdateApiTemplateRequest request
    );

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable("id") long id);

    @PostMapping("/{id}/clone")
    ApiResponse<ApiTemplateDetailResponse> cloneTemplate(@PathVariable("id") long id);

    @PutMapping("/{id}/enabled")
    ApiResponse<ApiTemplateDetailResponse> setEnabled(
        @PathVariable("id") long id,
        @Valid @RequestBody SetTemplateEnabledRequest request
    );

    @PostMapping("/dry-run")
    ApiResponse<DryRunTemplateResponse> dryRun(@Valid @RequestBody DryRunTemplateRequest request);
}
