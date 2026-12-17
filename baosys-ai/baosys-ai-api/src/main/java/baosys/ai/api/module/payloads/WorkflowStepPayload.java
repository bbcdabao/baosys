package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 多 RESTful 接口工作流中的单个执行步骤定义。
 */
public record WorkflowStepPayload(
    @NotBlank(message = "步骤标识不能为空")
    @Size(max = 64, message = "步骤标识不能超过 64 个字符")
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_]*$", message = "步骤标识须以字母开头，仅允许字母、数字和下划线")
    String stepKey,

    @NotBlank(message = "步骤名称不能为空")
    @Size(max = 128, message = "步骤名称不能超过 128 个字符")
    String name,

    Long targetServiceId,

    @NotNull(message = "步骤 HTTP 方法不能为空")
    HttpMethodType httpMethod,

    @NotBlank(message = "步骤请求路径模板不能为空")
    @Size(max = 512, message = "步骤请求路径模板不能超过 512 个字符")
    String pathTemplate,

    Map<String, String> queryTemplate,

    Map<String, String> headersTemplate,

    @Size(max = 16000, message = "步骤请求体模板不能超过 16000 个字符")
    String bodyTemplate,

    TargetAuthMode authMode,

    @Size(max = 256, message = "响应裁剪路径不能超过 256 个字符")
    String responseExtractPath,

    Map<String, String> outputMappings,

    @Size(max = 64, message = "条件槽位键不能超过 64 个字符")
    String conditionSlotKey,

    @Size(max = 256, message = "条件匹配值不能超过 256 个字符")
    String conditionEquals,

    Boolean continueOnError
) {}
