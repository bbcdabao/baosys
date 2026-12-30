package baosys.ai.api.module.contract;

import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.SetTargetServiceEnabledRequest;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.DiscoveredServicesResponse;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.api.module.responses.TargetServiceTestResponse;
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
 * AI 出站配置（原下游目标服务白名单）管理契约。
 */
public interface TargetServiceApi {

    String PREFIX = "/v1/target-services";

    @GetMapping
    ApiResponse<PageResponse<TargetServiceResponse>> list(
        @RequestParam(name = "systemCode", required = false) String systemCode,
        @RequestParam(name = "keyword", required = false) String keyword,
        @RequestParam(name = "enabled", required = false) Boolean enabled,
        @Min(0) @RequestParam(name = "page", defaultValue = "0") int page,
        @Min(1) @Max(200) @RequestParam(name = "size", defaultValue = "20") int size
    );

    @GetMapping("/discovered-services")
    ApiResponse<DiscoveredServicesResponse> listDiscoveredServices();

    @GetMapping("/{id}")
    ApiResponse<TargetServiceResponse> getById(@PathVariable("id") long id);

    @PostMapping
    ApiResponse<TargetServiceResponse> create(@Valid @RequestBody CreateTargetServiceRequest request);

    @PutMapping("/{id}")
    ApiResponse<TargetServiceResponse> update(
        @PathVariable("id") long id,
        @Valid @RequestBody UpdateTargetServiceRequest request
    );

    @PutMapping("/{id}/enabled")
    ApiResponse<TargetServiceResponse> setEnabled(
        @PathVariable("id") long id,
        @Valid @RequestBody SetTargetServiceEnabledRequest request
    );

    @PostMapping("/{id}/test")
    ApiResponse<TargetServiceTestResponse> testConnectivity(@PathVariable("id") long id);

    @DeleteMapping("/{id}")
    ApiResponse<Void> delete(@PathVariable("id") long id);
}
