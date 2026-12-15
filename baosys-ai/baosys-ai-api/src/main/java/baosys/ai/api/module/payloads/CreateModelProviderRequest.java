package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 新增 AI 模型配置请求。
 */
public record CreateModelProviderRequest(
    @NotBlank(message = "模型编码不能为空")
    @Size(max = 64, message = "模型编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "模型编码仅允许字母、数字、点、下划线和连字符")
    String providerCode,

    @NotBlank(message = "模型名称不能为空")
    @Size(max = 128, message = "模型名称不能超过 128 个字符")
    String name,

    @NotNull(message = "模型能力类型不能为空")
    ModelType modelType,

    @NotNull(message = "协议类型不能为空")
    ModelProtocol protocol,

    @NotBlank(message = "接口基址不能为空")
    @Size(max = 512, message = "接口基址不能超过 512 个字符")
    String baseUrl,

    @NotBlank(message = "模型标识不能为空")
    @Size(max = 128, message = "模型标识不能超过 128 个字符")
    String modelName,

    @Size(max = 1024, message = "API Key 长度不能超过 1024 个字符")
    String apiKey,

    Map<String, Object> capabilities,

    Map<String, Object> defaultParams,

    Boolean isDefault,

    @Min(value = 1, message = "优先级最小为 1")
    @Max(value = 10000, message = "优先级最大为 10000")
    Integer priority,

    Boolean enabled
) {}
