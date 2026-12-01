package baosys.manager.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;

/**
 * 新建账户请求。密码至少 8 个字符且不超过 BCrypt 支持的 72 个 UTF-8 字节。
 */
public record UserCreateRequest(
    @NotBlank(message = "账户名称不能为空")
    @Size(max = 32, message = "账户名称不能超过 32 个字符")
    String name,
    @NotBlank(message = "密码不能为空")
    String pass,
    @NotNull(message = "权限配置不能为空") Set<String> permissions,
    Boolean enabled,
    @NotBlank(message = "默认子系统不能为空") String defaultSystemType
) {
    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_UTF8_BYTES = 72;
}
