package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 创建企业知识库请求载荷。
 */
public record CreateKnowledgeBaseRequest(
    @NotBlank(message = "知识库编码不能为空")
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_-]{1,63}$", message = "知识库编码仅允许字母开头与字母数字下划线短横线")
    String kbCode,

    @NotBlank(message = "知识库名称不能为空")
    @Size(max = 128, message = "知识库名称不能超过 128 个字符")
    String name,

    @Size(max = 2000, message = "描述不能超过 2000 个字符")
    String description,

    Long embeddingModelId,

    Long rerankModelId,

    @Min(value = 100, message = "切片大小不能小于 100")
    @Max(value = 4000, message = "切片大小不能大于 4000")
    Integer chunkSize,

    @Min(value = 0, message = "切片重叠不能小于 0")
    @Max(value = 1000, message = "切片重叠不能大于 1000")
    Integer chunkOverlap,

    KnowledgeVisibilityScope visibilityScope,

    @Size(max = 128, message = "所需权限编码不能超过 128 个字符")
    String requiredPermission,

    Boolean enabled
) {}
