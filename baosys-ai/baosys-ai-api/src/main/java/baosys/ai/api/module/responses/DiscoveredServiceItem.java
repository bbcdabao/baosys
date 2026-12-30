package baosys.ai.api.module.responses;

/**
 * 微服务注册中心已发现的候选服务摘要。
 */
public record DiscoveredServiceItem(
    String serviceId,
    int instanceCount,
    String suggestedSystemCode,
    String suggestedContextPath,
    String suggestedScheme
) {}
