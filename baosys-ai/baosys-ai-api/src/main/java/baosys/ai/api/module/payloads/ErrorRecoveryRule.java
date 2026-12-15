package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 下游接口业务错误恢复规则：命中指定 HTTP 状态码、业务码或消息正则时，
 * 自动回退并重新引导用户修正目标槽位。
 */
public record ErrorRecoveryRule(
    Integer httpStatus,

    @Size(max = 64, message = "业务错误码不能超过 64 个字符")
    String bizCode,

    @Size(max = 256, message = "匹配正则不能超过 256 个字符")
    String messageRegex,

    @NotBlank(message = "回退槽位键不能为空")
    @Size(max = 64, message = "回退槽位键不能超过 64 个字符")
    String targetSlotKey,

    @NotBlank(message = "重试引导话术不能为空")
    @Size(max = 500, message = "重试引导话术不能超过 500 个字符")
    String retryPrompt
) {}
