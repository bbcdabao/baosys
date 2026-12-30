package baosys.ai.api.module.responses;

import java.util.List;

/**
 * 注册中心服务发现能力状态与可用服务列表响应。
 */
public record DiscoveredServicesResponse(
    boolean discoveryAvailable,
    List<DiscoveredServiceItem> services
) {}
