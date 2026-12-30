package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 新增 AI 出站配置请求。
 */
public record CreateTargetServiceRequest(
    @NotBlank(message = "服务编码不能为空")
    @Size(max = 64, message = "服务编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Z][A-Z0-9_-]*$", message = "服务编码须以大写字母开头，仅允许大写字母、数字、下划线和连字符")
    String serviceCode,

    @NotBlank(message = "服务名称不能为空")
    @Size(max = 128, message = "服务名称不能超过 128 个字符")
    String name,

    @NotBlank(message = "所属子系统编码不能为空")
    @Size(max = 64, message = "子系统编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Z][A-Z0-9_]*$", message = "子系统编码格式不合法")
    String systemCode,

    TargetRouteMode routeMode,

    @Size(max = 512, message = "服务基址不能超过 512 个字符")
    String baseUrl,

    @Size(max = 128, message = "服务发现标识不能超过 128 个字符")
    String discoveryServiceId,

    @Size(max = 16, message = "服务发现协议不能超过 16 个字符")
    String discoveryScheme,

    @Size(max = 256, message = "上下文路径不能超过 256 个字符")
    String contextPath,

    TargetAuthMode defaultAuthMode,

    Map<String, String> staticHeaders,

    TargetResponseProtocol responseProtocol,

    @Size(max = 128, message = "自定义成功码不能超过 128 个字符")
    String successCodes,

    List<String> allowedPathPrefixes,

    @Size(max = 256, message = "探活路径不能超过 256 个字符")
    String healthCheckPath,

    @Size(max = 512, message = "备注说明不能超过 512 个字符")
    String description,

    @Min(value = 1000, message = "超时时间不能小于 1000ms")
    @Max(value = 120000, message = "超时时间不能超过 120000ms")
    Integer timeoutMs,

    Boolean enabled
) {

    /**
     * 静态 URL 模式便捷构造方法。
     */
    public CreateTargetServiceRequest(
        String serviceCode,
        String name,
        String systemCode,
        String baseUrl,
        TargetAuthMode defaultAuthMode,
        Integer timeoutMs,
        Boolean enabled
    ) {
        this(
            serviceCode,
            name,
            systemCode,
            TargetRouteMode.STATIC_URL,
            baseUrl,
            null,
            null,
            null,
            defaultAuthMode,
            null,
            TargetResponseProtocol.BAOSYS_STANDARD,
            null,
            null,
            null,
            null,
            timeoutMs,
            enabled
        );
    }
}
