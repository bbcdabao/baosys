package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 可视化工作流在线沙箱调试（Dry-Run）请求载荷。
 */
public record DryRunWorkflowRequest(
    @NotBlank(message = "测试输入语句不能为空")
    @Size(max = 4000, message = "测试输入不能超过 4000 个字符")
    String userQuery,

    Map<String, Object> inputs,

    Map<String, Object> draftDslOverride,

    Boolean executeHttp,

    Long llmModelId
) {}
