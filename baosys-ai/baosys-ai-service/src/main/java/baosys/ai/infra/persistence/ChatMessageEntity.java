package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.InputMode;
import java.time.OffsetDateTime;

/**
 * {@code ai_message} 表实体。
 */
public record ChatMessageEntity(
    long id,
    long conversationId,
    String role,
    InputMode inputMode,
    String content,
    String metadataJson,
    OffsetDateTime createdAt
) {}
