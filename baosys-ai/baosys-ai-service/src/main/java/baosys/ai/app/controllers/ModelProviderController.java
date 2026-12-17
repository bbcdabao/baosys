package baosys.ai.app.controllers;

import baosys.ai.app.services.ModelProviderAppService;
import baosys.ai.api.module.contract.ModelProviderApi;
import baosys.ai.api.module.payloads.CreateModelProviderRequest;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.UpdateModelProviderRequest;
import baosys.ai.api.module.responses.ModelProviderResponse;
import baosys.ai.api.module.responses.ModelTestResponse;
import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import baosys.common.web.TraceIds;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 模型配置管理控制器。
 */
@RestController
@RequestMapping(ModelProviderApi.PREFIX)
public class ModelProviderController implements ModelProviderApi {

    private final ModelProviderAppService appService;

    public ModelProviderController(ModelProviderAppService appService) {
        this.appService = appService;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:list')")
    public ApiResponse<PageResponse<ModelProviderResponse>> list(
        ModelType modelType,
        String keyword,
        Boolean enabled,
        int page,
        int size
    ) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(
            appService.list(modelType, keyword, enabled, page, size),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:list')")
    public ApiResponse<ModelProviderResponse> getById(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.getById(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:manage')")
    public ApiResponse<ModelProviderResponse> create(CreateModelProviderRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.create(accountId, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:manage')")
    public ApiResponse<ModelProviderResponse> update(long id, UpdateModelProviderRequest request) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.update(id, request), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:manage')")
    public ApiResponse<Void> delete(long id) {
        CurrentAccount.requireAccountId();
        appService.delete(id);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:manage')")
    public ApiResponse<ModelProviderResponse> setDefault(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.setDefault(id), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:model:manage')")
    public ApiResponse<ModelTestResponse> test(long id) {
        CurrentAccount.requireAccountId();
        return ApiResponse.success(appService.testConnection(id), TraceIds.current());
    }
}
