package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotNull;

/**
 * 启停（一键熔断/恢复）AI 出站配置请求。
 */
public record SetTargetServiceEnabledRequest(
    @NotNull(message = "启停状态不能为空")
    Boolean enabled
) {}
