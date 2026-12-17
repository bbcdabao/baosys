package baosys.ai.app.controllers;

import baosys.ai.app.services.ApiTemplateAppService;
import baosys.ai.api.module.contract.ApiTemplateApi;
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
import baosys.common.web.TraceIds;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 接口调用模板与沙箱调试控制器。
 */
@RestController
@RequestMapping(ApiTemplateApi.PREFIX)
public class ApiTemplateController implements ApiTemplateApi {

    private final ApiTemplateAppService appService;

    public ApiTemplateController(ApiTemplateAppService appService) {
        this.appService = appService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:list')")
    public ApiResponse<PageResponse<ApiTemplateSummaryResponse>> list(
        String targetSystemCode,
        RiskLevel riskLevel,
        Boolean enabled,
        String keyword,
        int page,
        int size
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(
            appService.list(targetSystemCode, riskLevel, enabled, keyword, page, size),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:list')")
    public ApiResponse<ApiTemplateDetailResponse> getById(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.getById(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:create')")
    public ApiResponse<ApiTemplateDetailResponse> create(CreateApiTemplateRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.create(accountId, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:update')")
    public ApiResponse<ApiTemplateDetailResponse> update(long id, UpdateApiTemplateRequest request) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.update(id, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:delete')")
    public ApiResponse<Void> delete(long id) {
        CurrentAccount.requireAccountId();
        appService.delete(id);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:create')")
    public ApiResponse<ApiTemplateDetailResponse> cloneTemplate(long id) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.cloneTemplate(accountId, id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:update')")
    public ApiResponse<ApiTemplateDetailResponse> setEnabled(
        long id,
        SetTemplateEnabledRequest request
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.setEnabled(id, request.enabled()), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:template:test')")
    public ApiResponse<DryRunTemplateResponse> dryRun(DryRunTemplateRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        return ApiResponse.success(
            appService.dryRun(accountId, bearerToken, request),
            TraceIds.current()
        );
    }
}
