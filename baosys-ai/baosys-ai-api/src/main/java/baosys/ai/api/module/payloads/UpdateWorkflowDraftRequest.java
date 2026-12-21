package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 更新可视化工作流草稿 DSL 与元数据请求载荷。
 */
public record UpdateWorkflowDraftRequest(
    @NotBlank(message = "工作流名称不能为空")
    @Size(max = 128, message = "工作流名称不能超过 128 个字符")
    String name,

    @Size(max = 2000, message = "描述不能超过 2000 个字符")
    String description,

    @Size(max = 64, message = "目标子系统编码不能超过 64 个字符")
    String targetSystemCode,

    WorkflowExposureMode exposureMode,

    List<String> sampleUtterances,

    @Size(max = 128, message = "所需权限编码不能超过 128 个字符")
    String requiredPermission,

    Map<String, Object> draftDsl,

    Boolean enabled
) {}
