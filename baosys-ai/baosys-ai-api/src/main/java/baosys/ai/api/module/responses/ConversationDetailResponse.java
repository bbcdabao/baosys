package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 会话详情（历史消息 + 当前工作流状态）。
 */
public record ConversationDetailResponse(
    String sessionUuid,
    String sourceSystemCode,
    String title,
    WorkflowStateView workflow,
    List<ChatMessageResponse> messages
) {}
