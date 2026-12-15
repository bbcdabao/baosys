package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.CreateModelProviderRequest;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.UpdateModelProviderRequest;
import baosys.ai.api.module.responses.ModelProviderResponse;
import baosys.ai.api.module.responses.ModelTestResponse;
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
 * AI 模型配置管理契约。
 */
public interface ModelProviderApi {

    String PREFIX = "/v1/models";

    @GetMapping
    ApiResponse<PageResponse<ModelProviderResponse>> list(
        @RequestParam(name = "modelType", required = false) ModelType modelType,
        @RequestParam(name = "keyword", required = false) String keyword,
        @RequestParam(name = "enabled", required = false) Boolean enabled,
        @Min(0) @RequestParam(name = "page", defaultValue = "0") int page,
        @Min(1) @Max(200) @RequestParam(name = "size", defaultValue = "20") int size
    );

    @GetMapping("/{id}")
    ApiResponse<ModelProviderResponse> getById(@PathVariable("id") long id);

    @PostMapping
    ApiResponse<ModelProviderResponse> create(@Valid @RequestBody CreateModelProviderRequest request);

    @PutMapping("/{id}")
    ApiResponse<ModelProviderResponse> update(
        @PathVariable("id") long id,
        @Valid @RequestBody UpdateModelProviderRequest request
    );

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable("id") long id);

    @PutMapping("/{id}/default")
    ApiResponse<ModelProviderResponse> setDefault(@PathVariable("id") long id);

    @PostMapping("/{id}/test")
    ApiResponse<ModelTestResponse> test(@PathVariable("id") long id);
}
