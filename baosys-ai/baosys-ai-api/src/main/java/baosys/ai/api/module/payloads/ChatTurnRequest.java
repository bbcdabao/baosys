package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 发起一轮自然语言对话请求。
 */
public record ChatTurnRequest(
    @Size(max = 64, message = "会话标识不能超过 64 个字符")
    String sessionUuid,

    @Size(max = 64, message = "来源子系统编码不能超过 64 个字符")
    String sourceSystemCode,

    @NotBlank(message = "消息内容不能为空")
    @Size(max = 4000, message = "单次消息不能超过 4000 个字符")
    String message,

    InputMode inputMode,

    Long llmModelId,

    Boolean voiceReply,

    Map<String, Object> pageContext
) {

    /**
     * 兼容未传页面上下文的旧构造签名。
     */
    public ChatTurnRequest(
        String sessionUuid,
        String sourceSystemCode,
        String message,
        InputMode inputMode,
        Long llmModelId,
        Boolean voiceReply
    ) {
        this(sessionUuid, sourceSystemCode, message, inputMode, llmModelId, voiceReply, null);
    }
}
