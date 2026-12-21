package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 知识库在线召回命中测试请求载荷（服务端强制叠加当前登录用户权限前置过滤）。
 */
public record KnowledgeSearchRequest(
    @NotBlank(message = "检索问题不能为空")
    @Size(max = 1000, message = "检索问题不能超过 1000 个字符")
    String query,

    List<Long> knowledgeBaseIds,

    @Min(value = 1, message = "TopK 至少为 1")
    @Max(value = 20, message = "TopK 不能超过 20")
    Integer topK,

    Boolean useRerank
) {}
