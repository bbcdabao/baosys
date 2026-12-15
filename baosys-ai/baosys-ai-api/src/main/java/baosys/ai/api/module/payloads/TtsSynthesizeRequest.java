package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 语音合成（TTS）请求。
 */
public record TtsSynthesizeRequest(
    @NotBlank(message = "待合成文本不能为空")
    @Size(max = 2000, message = "单次合成文本不能超过 2000 个字符")
    String text,

    Long ttsModelId,

    @Size(max = 64, message = "音色名称不能超过 64 个字符")
    String voice,

    @Size(max = 32, message = "语种标识不能超过 32 个字符")
    String languageType
) {}
