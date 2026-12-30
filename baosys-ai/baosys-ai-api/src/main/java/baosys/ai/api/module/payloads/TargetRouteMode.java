package baosys.ai.api.module.payloads;

/**
 * AI 出站目标服务的网络寻址模式。
 */
public enum TargetRouteMode {
    /**
     * 静态 HTTP/HTTPS 基址直连（适合单机内部服务、老系统与外部第三方接口）。
     */
    STATIC_URL,

    /**
     * 微服务注册中心动态发现（如 Nacos / Consul / Eureka / K8s Service）。
     */
    SERVICE_DISCOVERY
}
