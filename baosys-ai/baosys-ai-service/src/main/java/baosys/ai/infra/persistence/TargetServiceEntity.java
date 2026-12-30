package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
import java.time.OffsetDateTime;

/**
 * {@code ai_target_service} 表实体（AI 出站配置）。
 */
public record TargetServiceEntity(
    long id,
    String serviceCode,
    String name,
    String systemCode,
    TargetRouteMode routeMode,
    String baseUrl,
    String discoveryServiceId,
    String discoveryScheme,
    String contextPath,
    TargetAuthMode defaultAuthMode,
    String staticHeadersCiphertext,
    String staticHeadersMaskJson,
    TargetResponseProtocol responseProtocol,
    String successCodes,
    String allowedPathPrefixesJson,
    String healthCheckPath,
    String description,
    int timeoutMs,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {

    /**
     * 静态 URL 模式便捷构造方法。
     */
    public TargetServiceEntity(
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
    ) {
        this(
            id,
            serviceCode,
            name,
            systemCode,
            TargetRouteMode.STATIC_URL,
            baseUrl,
            null,
            "http",
            null,
            defaultAuthMode,
            null,
            "{}",
            TargetResponseProtocol.BAOSYS_STANDARD,
            null,
            "[]",
            null,
            null,
            timeoutMs,
            enabled,
            createdBy,
            createdAt,
            updatedAt
        );
    }

    /**
     * 生成用于界面展示与预览的统一目标地址表达。
     */
    public String displayEndpoint() {
        TargetRouteMode effectiveMode = routeMode == null ? TargetRouteMode.STATIC_URL : routeMode;
        if (effectiveMode == TargetRouteMode.SERVICE_DISCOVERY) {
            String prefix = "https".equalsIgnoreCase(discoveryScheme) ? "lb+https://" : "lb://";
            String serviceId = discoveryServiceId == null ? "" : discoveryServiceId.trim();
            String ctx = contextPath == null ? "" : contextPath.trim();
            return prefix + serviceId + ctx;
        }
        return baseUrl == null ? "" : baseUrl;
    }

    /**
     * 返回非空的路由模式，默认 {@link TargetRouteMode#STATIC_URL}。
     */
    public TargetRouteMode effectiveRouteMode() {
        return routeMode == null ? TargetRouteMode.STATIC_URL : routeMode;
    }

    /**
     * 返回非空的响应成功判定协议，默认 {@link TargetResponseProtocol#BAOSYS_STANDARD}。
     */
    public TargetResponseProtocol effectiveResponseProtocol() {
        return responseProtocol == null ? TargetResponseProtocol.BAOSYS_STANDARD : responseProtocol;
    }

    /**
     * 是否已配置服务级加密静态请求头。
     */
    public boolean hasStaticHeaders() {
        return staticHeadersCiphertext != null && !staticHeadersCiphertext.isBlank();
    }
}
