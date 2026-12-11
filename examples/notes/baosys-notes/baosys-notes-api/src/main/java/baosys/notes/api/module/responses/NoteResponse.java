package baosys.notes.api.module.responses;

import java.time.OffsetDateTime;

/**
 * 便笺响应契约；{@code ownerAccountId} 使用稳定的账户 ID（JWT {@code account_id}）。
 */
public record NoteResponse(
    long id,
    long ownerAccountId,
    String title,
    String content,
    OffsetDateTime createdAt
) {}
