package baosys.ai.api.module.contract;

import baosys.ai.api.module.responses.InvocationAuditResponse;
import baosys.ai.api.module.responses.InvocationAuditStatsResponse;
import baosys.common.api.ApiResponse;
import baosys.common.api.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * AI 接口调用审计日志与出站统计查询契约。
 */
public interface InvocationAuditApi {

    String PREFIX = "/v1/audits";

    @GetMapping
    ApiResponse<PageResponse<InvocationAuditResponse>> list(
        @RequestParam(name = "templateCode", required = false) String templateCode,
        @RequestParam(name = "targetSystemCode", required = false) String targetSystemCode,
        @RequestParam(name = "success", required = false) Boolean success,
        @Min(0) @RequestParam(name = "page", defaultValue = "0") int page,
        @Min(1) @Max(200) @RequestParam(name = "size", defaultValue = "20") int size
    );

    @GetMapping("/stats")
    ApiResponse<InvocationAuditStatsResponse> stats(
        @Min(1) @Max(90) @RequestParam(name = "days", defaultValue = "7") int days
    );

    @GetMapping("/{id}")
    ApiResponse<InvocationAuditResponse> getById(@PathVariable("id") long id);
}
