package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 更新目标服务白名单请求。
 */
public record UpdateTargetServiceRequest(
    @NotBlank(message = "服务名称不能为空")
    @Size(max = 128, message = "服务名称不能超过 128 个字符")
    String name,

    @NotBlank(message = "所属子系统编码不能为空")
    @Size(max = 64, message = "子系统编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Z][A-Z0-9_]*$", message = "子系统编码格式不合法")
    String systemCode,

    @NotBlank(message = "服务基址不能为空")
    @Size(max = 512, message = "服务基址不能超过 512 个字符")
    String baseUrl,

    TargetAuthMode defaultAuthMode,

    @Min(value = 1000, message = "超时时间不能小于 1000ms")
    @Max(value = 120000, message = "超时时间不能超过 120000ms")
    Integer timeoutMs,

    Boolean enabled
) {}
