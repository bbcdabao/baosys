package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.InputMode;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 对话消息记录响应。
 */
public record ChatMessageResponse(
    long id,
    String role,
    InputMode inputMode,
    String content,
    Map<String, Object> metadata,
    OffsetDateTime createdAt
) {}
