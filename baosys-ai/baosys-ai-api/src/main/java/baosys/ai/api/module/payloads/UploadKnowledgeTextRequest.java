package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 直接提交纯文本/Markdown 内容作为知识库文档的请求载荷。
 */
public record UploadKnowledgeTextRequest(
    @NotBlank(message = "文档标题不能为空")
    @Size(max = 256, message = "文档标题不能超过 256 个字符")
    String title,

    @Size(max = 256, message = "文件名不能超过 256 个字符")
    String fileName,

    @NotBlank(message = "文档正文不能为空")
    String content,

    KnowledgeVisibilityScope visibilityScope,

    @Size(max = 128, message = "独立权限编码不能超过 128 个字符")
    String requiredPermission
) {}
