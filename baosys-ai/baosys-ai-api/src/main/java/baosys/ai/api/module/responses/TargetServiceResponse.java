package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * AI 出站配置响应（敏感静态请求头仅返回脱敏掩码，绝不暴露明文）。
 */
public record TargetServiceResponse(
    long id,
    String serviceCode,
    String name,
    String systemCode,
    TargetRouteMode routeMode,
    String baseUrl,
    String discoveryServiceId,
    String discoveryScheme,
    String contextPath,
    String displayEndpoint,
    TargetAuthMode defaultAuthMode,
    boolean hasStaticHeaders,
    Map<String, String> staticHeadersMask,
    TargetResponseProtocol responseProtocol,
    String successCodes,
    List<String> allowedPathPrefixes,
    String healthCheckPath,
    String description,
    int timeoutMs,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
