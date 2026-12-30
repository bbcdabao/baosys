package baosys.ai.app.controllers;

import baosys.ai.api.module.contract.TargetServiceApi;
import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.SetTargetServiceEnabledRequest;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.DiscoveredServicesResponse;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.api.module.responses.TargetServiceTestResponse;
import baosys.ai.app.services.TargetServiceAppService;
import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import baosys.common.web.TraceIds;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 出站配置（原下游目标服务白名单）管理控制器。
 */
@RestController
@RequestMapping(TargetServiceApi.PREFIX)
public class TargetServiceController implements TargetServiceApi {

    private final TargetServiceAppService appService;

    public TargetServiceController(TargetServiceAppService appService) {
        this.appService = appService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:list')")
    public ApiResponse<PageResponse<TargetServiceResponse>> list(
        String systemCode,
        String keyword,
        Boolean enabled,
        int page,
        int size
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(
            appService.list(systemCode, keyword, enabled, page, size),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:list')")
    public ApiResponse<DiscoveredServicesResponse> listDiscoveredServices() {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.listDiscoveredServices(), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:list')")
    public ApiResponse<TargetServiceResponse> getById(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.getById(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:manage')")
    public ApiResponse<TargetServiceResponse> create(CreateTargetServiceRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.create(accountId, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:manage')")
    public ApiResponse<TargetServiceResponse> update(long id, UpdateTargetServiceRequest request) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.update(id, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:manage')")
    public ApiResponse<TargetServiceResponse> setEnabled(
        long id,
        SetTargetServiceEnabledRequest request
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(
            appService.setEnabled(id, Boolean.TRUE.equals(request.enabled())),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:manage')")
    public ApiResponse<TargetServiceTestResponse> testConnectivity(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.testConnectivity(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:service:manage')")
    public ApiResponse<Void> delete(long id) {
        CurrentAccount.requireAccountId();
        appService.delete(id);
        return ApiResponse.success(null, TraceIds.current());
    }
}
