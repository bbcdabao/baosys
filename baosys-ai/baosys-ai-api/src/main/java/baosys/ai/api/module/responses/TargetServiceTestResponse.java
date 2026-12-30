package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.TargetRouteMode;

/**
 * AI 出站配置连通性探活响应。
 */
public record TargetServiceTestResponse(
    boolean reachable,
    TargetRouteMode routeMode,
    String resolvedTarget,
    Integer discoveredInstanceCount,
    Integer httpStatus,
    int latencyMs,
    String message
) {}
