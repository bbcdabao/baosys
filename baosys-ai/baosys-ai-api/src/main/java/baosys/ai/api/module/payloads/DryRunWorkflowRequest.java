package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 可视化工作流在线沙箱调试（Dry-Run）请求载荷，支持中断后的多轮交互恢复。
 */
public record DryRunWorkflowRequest(
    @Size(max = 4000, message = "测试输入不能超过 4000 个字符")
    String userQuery,

    Map<String, Object> inputs,

    Map<String, Object> draftDslOverride,

    Boolean executeHttp,

    Long llmModelId,

    @Size(max = 128, message = "调试会话标识不能超过 128 个字符")
    String dryRunId,

    @Size(max = 32, message = "恢复动作不能超过 32 个字符")
    String resumeAction,

    @Size(max = 4000, message = "恢复消息不能超过 4000 个字符")
    String resumeMessage,

    @Size(max = 128, message = "槽位键名不能超过 128 个字符")
    String resumeSlotKey,

    Map<String, Object> resumeValues,

    Map<String, String> resumeSensitiveValues
) {

    /**
     * 兼容首次单轮 Dry-Run 构造签名。
     */
    public DryRunWorkflowRequest(
        String userQuery,
        Map<String, Object> inputs,
        Map<String, Object> draftDslOverride,
        Boolean executeHttp,
        Long llmModelId
    ) {
        this(
            userQuery,
            inputs,
            draftDslOverride,
            executeHttp,
            llmModelId,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public boolean isResumeRequest() {
        return dryRunId != null && !dryRunId.isBlank()
            && resumeAction != null && !resumeAction.isBlank();
    }
}
