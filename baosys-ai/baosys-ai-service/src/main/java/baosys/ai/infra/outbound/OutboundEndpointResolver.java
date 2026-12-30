package baosys.ai.infra.outbound;

import baosys.ai.api.module.payloads.TargetRouteMode;
import baosys.ai.api.module.responses.DiscoveredServiceItem;
import baosys.ai.api.module.responses.DiscoveredServicesResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.http.SafeUrlValidator;
import baosys.ai.infra.persistence.TargetServiceEntity;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * AI 出站统一寻址解析器：同时支持静态 URL 与微服务注册中心动态发现（含本地回退映射）。
 */
@Service
public class OutboundEndpointResolver {

    private static final Pattern DISCOVERY_SERVICE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]*$");

    private final LoadBalancerClient loadBalancerClient;
    private final DiscoveryClient discoveryClient;
    private final AiOutboundProperties properties;
    private final Map<String, AtomicInteger> roundRobinCounters = new ConcurrentHashMap<>();

    @Autowired
    public OutboundEndpointResolver(
        ObjectProvider<LoadBalancerClient> loadBalancerClientProvider,
        ObjectProvider<DiscoveryClient> discoveryClientProvider,
        AiOutboundProperties properties
    ) {
        this(
            loadBalancerClientProvider == null ? null : loadBalancerClientProvider.getIfAvailable(),
            discoveryClientProvider == null ? null : discoveryClientProvider.getIfAvailable(),
            properties
        );
    }

    private OutboundEndpointResolver(
        LoadBalancerClient loadBalancerClient,
        DiscoveryClient discoveryClient,
        AiOutboundProperties properties
    ) {
        this.loadBalancerClient = loadBalancerClient;
        this.discoveryClient = discoveryClient;
        this.properties = properties == null ? new AiOutboundProperties() : properties;
    }

    /**
     * 使用指定客户端构造解析器，供非 Spring 上下文或测试显式装配。
     */
    public static OutboundEndpointResolver of(
        LoadBalancerClient loadBalancerClient,
        DiscoveryClient discoveryClient,
        AiOutboundProperties properties
    ) {
        return new OutboundEndpointResolver(loadBalancerClient, discoveryClient, properties);
    }

    /**
     * 创建一个仅支持静态 URL（无注册中心）的轻量默认解析器，供非 Spring 上下文单元测试复用。
     */
    public static OutboundEndpointResolver staticOnly() {
        return of(null, null, new AiOutboundProperties());
    }

    /**
     * 校验服务发现标识格式。
     */
    public static String normalizeDiscoveryServiceId(String rawServiceId) {
        if (rawServiceId == null || rawServiceId.isBlank()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_113",
                "服务发现模式下服务标识不能为空"
            );
        }
        String trimmed = rawServiceId.trim();
        if (!DISCOVERY_SERVICE_ID_PATTERN.matcher(trimmed).matches()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_113",
                "服务发现标识格式不合法，仅允许字母、数字、点、下划线与连字符"
            );
        }
        return trimmed;
    }

    /**
     * 规范化服务发现协议（仅允许 http / https，默认 http）。
     */
    public static String normalizeDiscoveryScheme(String rawScheme) {
        if (rawScheme == null || rawScheme.isBlank()) {
            return "http";
        }
        String lower = rawScheme.trim().toLowerCase(Locale.ROOT);
        if (!"http".equals(lower) && !"https".equals(lower)) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_114",
                "服务发现协议仅允许 http 或 https"
            );
        }
        return lower;
    }

    /**
     * 解析出站配置的实际可请求 HTTP/HTTPS 基址（含服务发现动态选实例与本地映射兜底）。
     */
    public ResolvedEndpoint resolveBaseUrl(TargetServiceEntity service) {
        TargetRouteMode mode = service.effectiveRouteMode();
        if (mode == TargetRouteMode.STATIC_URL) {
            String normalized = SafeUrlValidator.normalizeHttpBaseUrl(
                service.baseUrl(),
                "出站服务基址"
            );
            return new ResolvedEndpoint(normalized, TargetRouteMode.STATIC_URL, null);
        }

        String serviceId = normalizeDiscoveryServiceId(service.discoveryServiceId());
        String scheme = normalizeDiscoveryScheme(service.discoveryScheme());
        String contextPath = OutboundPathGuard.normalizeContextPath(service.contextPath());

        // 1. 优先检查本地开发映射兜底（方便单机无注册中心环境联调 SERVICE_DISCOVERY 配置）。
        String overrideBase = findDiscoveryOverride(serviceId);
        if (overrideBase != null) {
            String normalized = SafeUrlValidator.normalizeHttpBaseUrl(
                overrideBase,
                "服务发现本地映射基址"
            );
            return new ResolvedEndpoint(
                appendContextPath(normalized, contextPath),
                TargetRouteMode.SERVICE_DISCOVERY,
                1
            );
        }

        Integer instanceCount = countInstancesIfAvailable(serviceId);

        // 2. 优先使用 Spring Cloud 标准 LoadBalancerClient 选实例。
        if (loadBalancerClient != null) {
            ServiceInstance chosen = loadBalancerClient.choose(serviceId);
            if (chosen == null) {
                throw new AiBusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_503_102",
                    "服务发现中未找到可用健康实例: " + serviceId
                );
            }
            String instanceBase = buildInstanceBaseUrl(chosen, scheme, contextPath);
            int count = instanceCount != null ? instanceCount : 1;
            return new ResolvedEndpoint(instanceBase, TargetRouteMode.SERVICE_DISCOVERY, count);
        }

        // 3. 退化使用 DiscoveryClient 原子轮询选实例。
        if (discoveryClient != null) {
            List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
            if (instances == null || instances.isEmpty()) {
                throw new AiBusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_503_102",
                    "服务发现中未找到可用健康实例: " + serviceId
                );
            }
            AtomicInteger counter = roundRobinCounters.computeIfAbsent(
                serviceId,
                ignored -> new AtomicInteger(0)
            );
            int idx = Math.floorMod(counter.getAndIncrement(), instances.size());
            ServiceInstance chosen = instances.get(idx);
            String instanceBase = buildInstanceBaseUrl(chosen, scheme, contextPath);
            return new ResolvedEndpoint(instanceBase, TargetRouteMode.SERVICE_DISCOVERY, instances.size());
        }

        throw new AiBusinessException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "AI_503_101",
            "当前运行环境未启用微服务发现组件，请接入注册中心、配置本地映射或切换为静态 URL 模式: " + serviceId
        );
    }

    /**
     * 解析用于 Dry-Run 仅预览的基址：当环境未启用服务发现时不报错，优雅返回逻辑地址 {@code lb://...}。
     */
    public String resolvePreviewBaseUrl(TargetServiceEntity service) {
        if (service.effectiveRouteMode() == TargetRouteMode.STATIC_URL) {
            return SafeUrlValidator.normalizeHttpBaseUrl(service.baseUrl(), "出站服务基址");
        }
        try {
            return resolveBaseUrl(service).baseUrl();
        } catch (AiBusinessException ex) {
            return service.displayEndpoint();
        }
    }

    /**
     * 查询当前注册中心已发现的服务列表，供前端创建出站配置时辅助点选（不隐式写入数据库）。
     */
    public DiscoveredServicesResponse listDiscoveredServices() {
        List<DiscoveredServiceItem> items = new ArrayList<>();
        boolean discoveryAvailable = discoveryClient != null || loadBalancerClient != null;

        if (discoveryClient != null) {
            List<String> serviceIds = discoveryClient.getServices();
            if (serviceIds != null) {
                for (String serviceId : serviceIds) {
                    if (serviceId == null || serviceId.isBlank()) {
                        continue;
                    }
                    List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
                    int count = instances == null ? 0 : instances.size();
                    ServiceInstance sample = (instances != null && !instances.isEmpty())
                        ? instances.get(0)
                        : null;
                    items.add(buildDiscoveredItem(serviceId.trim(), count, sample));
                }
            }
        }

        // 同时合并本地配置了 discovery-overrides 但尚未在注册中心出现的条目，方便本地联调。
        if (!properties.getDiscoveryOverrides().isEmpty()) {
            discoveryAvailable = true;
            for (String overrideId : properties.getDiscoveryOverrides().keySet()) {
                if (overrideId == null || overrideId.isBlank()) {
                    continue;
                }
                boolean exists = items.stream()
                    .anyMatch(item -> item.serviceId().equalsIgnoreCase(overrideId.trim()));
                if (!exists) {
                    items.add(new DiscoveredServiceItem(overrideId.trim(), 1, null, null, "http"));
                }
            }
        }

        return new DiscoveredServicesResponse(discoveryAvailable, items);
    }

    private DiscoveredServiceItem buildDiscoveredItem(
        String serviceId,
        int instanceCount,
        ServiceInstance sample
    ) {
        if (sample == null) {
            return new DiscoveredServiceItem(serviceId, instanceCount, null, null, "http");
        }
        Map<String, String> meta = sample.getMetadata();
        String suggestedSystem = readMeta(meta, "baosys.ai.system-code", "baosys.system-code");
        String suggestedContext = readMeta(
            meta,
            "baosys.ai.context-path",
            "server.servlet.context-path",
            "context-path"
        );
        String suggestedScheme = readMeta(meta, "baosys.ai.scheme");
        if (suggestedScheme == null || suggestedScheme.isBlank()) {
            suggestedScheme = sample.isSecure() ? "https" : "http";
        }
        return new DiscoveredServiceItem(
            serviceId,
            instanceCount,
            suggestedSystem,
            suggestedContext,
            suggestedScheme
        );
    }

    private String findDiscoveryOverride(String serviceId) {
        for (Map.Entry<String, String> entry : properties.getDiscoveryOverrides().entrySet()) {
            if (entry.getKey() != null
                && entry.getKey().trim().equalsIgnoreCase(serviceId)
                && entry.getValue() != null
                && !entry.getValue().isBlank()) {
                return entry.getValue().trim();
            }
        }
        return null;
    }

    private Integer countInstancesIfAvailable(String serviceId) {
        if (discoveryClient == null) {
            return null;
        }
        List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
        return instances == null ? 0 : instances.size();
    }

    private static String buildInstanceBaseUrl(
        ServiceInstance instance,
        String configuredScheme,
        String contextPath
    ) {
        String effectiveScheme = (instance.isSecure() || "https".equalsIgnoreCase(configuredScheme))
            ? "https"
            : "http";
        URI uri = instance.getUri();
        String host = instance.getHost();
        int port = instance.getPort();
        String base;
        if (host != null && !host.isBlank()) {
            base = port > 0
                ? effectiveScheme + "://" + host + ":" + port
                : effectiveScheme + "://" + host;
        } else if (uri != null) {
            base = uri.toString();
        } else {
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_102",
                "服务实例缺少有效主机地址: " + instance.getServiceId()
            );
        }
        String normalized = SafeUrlValidator.normalizeHttpBaseUrl(base, "服务发现实例基址");
        return appendContextPath(normalized, contextPath);
    }

    private static String appendContextPath(String baseUrl, String contextPath) {
        if (contextPath == null || contextPath.isBlank()) {
            return baseUrl;
        }
        if (baseUrl.endsWith(contextPath)) {
            return baseUrl;
        }
        return baseUrl + contextPath;
    }

    private static String readMeta(Map<String, String> meta, String... keys) {
        if (meta == null || meta.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            String value = meta.get(key);
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    /**
     * 寻址解析结果。
     */
    public record ResolvedEndpoint(
        String baseUrl,
        TargetRouteMode routeMode,
        Integer discoveredInstanceCount
    ) {}
}
