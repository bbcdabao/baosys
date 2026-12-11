package baosys.notes.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 新建便笺请求契约。
 */
public record CreateNoteRequest(
    @NotBlank(message = "便笺标题不能为空")
    @Size(max = 120, message = "便笺标题不能超过 120 个字符")
    String title,
    @Size(max = 2000, message = "便笺内容不能超过 2000 个字符")
    String content
) {}
