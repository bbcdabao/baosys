package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 提交密码等敏感槽位参数请求（明文绝不经过大模型、不写入消息历史与审计表）。
 */
public record SubmitSecureSlotRequest(
    @NotBlank(message = "槽位键不能为空")
    @Size(max = 64, message = "槽位键不能超过 64 个字符")
    String slotKey,

    @NotBlank(message = "参数值不能为空")
    @Size(max = 1024, message = "参数值长度不能超过 1024 个字符")
    String value
) {}
