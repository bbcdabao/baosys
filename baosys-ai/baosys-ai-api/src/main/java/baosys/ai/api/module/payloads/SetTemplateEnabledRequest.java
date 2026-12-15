package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotNull;

/**
 * 启停接口模板请求。
 */
public record SetTemplateEnabledRequest(
    @NotNull(message = "启用状态不能为空")
    Boolean enabled
) {}
