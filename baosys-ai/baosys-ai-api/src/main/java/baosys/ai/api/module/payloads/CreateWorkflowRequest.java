package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 新建可视化 DAG 工作流请求载荷。
 */
public record CreateWorkflowRequest(
    @NotBlank(message = "工作流编码不能为空")
    @Pattern(regexp = "^[A-Za-z][A-Za-z0-9_-]{1,63}$", message = "工作流编码仅允许字母开头与字母数字下划线短横线")
    String workflowCode,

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
