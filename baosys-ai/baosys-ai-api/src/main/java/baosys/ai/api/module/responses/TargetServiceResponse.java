package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.TargetAuthMode;
import java.time.OffsetDateTime;

/**
 * 下游目标服务白名单响应。
 */
public record TargetServiceResponse(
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
