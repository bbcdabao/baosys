package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 将工作流回滚到指定历史发布版本快照的请求载荷。
 */
public record RollbackWorkflowRequest(
    @NotNull(message = "目标版本号不能为空")
    @Min(value = 1, message = "目标版本号必须大于等于 1")
    Integer targetVersion,

    @Size(max = 500, message = "回滚说明不能超过 500 个字符")
    String changeSummary
) {}
