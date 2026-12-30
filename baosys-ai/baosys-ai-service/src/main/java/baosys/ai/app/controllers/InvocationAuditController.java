package baosys.ai.app.controllers;

import baosys.ai.api.module.contract.InvocationAuditApi;
import baosys.ai.api.module.responses.InvocationAuditResponse;
import baosys.ai.api.module.responses.InvocationAuditStatsResponse;
import baosys.ai.app.services.InvocationAuditAppService;
import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import baosys.common.web.TraceIds;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 调用审计日志与出站统计查询控制器。
 */
@RestController
@RequestMapping(InvocationAuditApi.PREFIX)
public class InvocationAuditController implements InvocationAuditApi {

    private final InvocationAuditAppService appService;

    public InvocationAuditController(InvocationAuditAppService appService) {
        this.appService = appService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:audit:list')")
    public ApiResponse<PageResponse<InvocationAuditResponse>> list(
        String templateCode,
        String targetSystemCode,
        Boolean success,
        int page,
        int size
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(
            appService.list(templateCode, targetSystemCode, success, page, size),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAnyAuthority('AI:audit:list', 'AI:service:list')")
    public ApiResponse<InvocationAuditStatsResponse> stats(int days) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.stats(days), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:audit:list')")
    public ApiResponse<InvocationAuditResponse> getById(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.getById(id), TraceIds.current());
    }
}
