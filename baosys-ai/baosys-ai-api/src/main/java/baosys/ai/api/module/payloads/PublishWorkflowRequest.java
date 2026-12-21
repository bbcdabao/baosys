package baosys.ai.api.module.payloads;

import jakarta.validation.constraints.Size;

/**
 * 发布工作流草稿为不可变版本快照请求载荷。
 */
public record PublishWorkflowRequest(
    @Size(max = 500, message = "变更说明不能超过 500 个字符")
    String changeSummary
) {}
