package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.TargetAuthMode;
import java.time.OffsetDateTime;

/**
 * {@code ai_target_service} 表实体。
 */
public record TargetServiceEntity(
    long id,
    String serviceCode,
    String name,
    String systemCode,
    String baseUrl,
    TargetAuthMode defaultAuthMode,
    int timeoutMs,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
