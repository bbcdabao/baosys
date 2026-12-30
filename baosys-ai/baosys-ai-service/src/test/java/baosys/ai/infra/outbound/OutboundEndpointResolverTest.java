package baosys.ai.infra.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
import baosys.ai.api.module.responses.DiscoveredServicesResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.persistence.TargetServiceEntity;
import java.io.IOException;
import java.net.URI;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerRequest;
import org.springframework.cloud.client.loadbalancer.Request;

class OutboundEndpointResolverTest {

    @Test
    void resolvesStaticUrlAndNormalizesTrailingSlash() {
        OutboundEndpointResolver resolver = OutboundEndpointResolver.staticOnly();
        TargetServiceEntity svc = staticService("http://127.0.0.1:9090/baosys-manager/");

        OutboundEndpointResolver.ResolvedEndpoint resolved = resolver.resolveBaseUrl(svc);
        assertThat(resolved.baseUrl()).isEqualTo("http://127.0.0.1:9090/baosys-manager");
        assertThat(resolved.routeMode()).isEqualTo(TargetRouteMode.STATIC_URL);
        assertThat(resolved.discoveredInstanceCount()).isNull();
    }

    @Test
    void resolvesServiceDiscoveryViaLoadBalancerClientWithContextPath() {
        ServiceInstance inst = new DefaultServiceInstance(
            "mgr-1",
            "baosys-manager",
            "10.0.0.12",
            9090,
            false,
            Map.of("baosys.ai.system-code", "MGR", "baosys.ai.context-path", "/baosys-manager")
        );
        LoadBalancerClient lb = new StubLoadBalancerClient(Map.of("baosys-manager", inst));
        DiscoveryClient dc = new StubDiscoveryClient(Map.of("baosys-manager", List.of(inst)));
        OutboundEndpointResolver resolver = OutboundEndpointResolver.of(lb, dc, new AiOutboundProperties());

        TargetServiceEntity svc = discoveryService("baosys-manager", "http", "/baosys-manager");
        OutboundEndpointResolver.ResolvedEndpoint resolved = resolver.resolveBaseUrl(svc);

        assertThat(resolved.baseUrl()).isEqualTo("http://10.0.0.12:9090/baosys-manager");
        assertThat(resolved.routeMode()).isEqualTo(TargetRouteMode.SERVICE_DISCOVERY);
        assertThat(resolved.discoveredInstanceCount()).isEqualTo(1);

        DiscoveredServicesResponse discovered = resolver.listDiscoveredServices();
        assertThat(discovered.discoveryAvailable()).isTrue();
        assertThat(discovered.services()).hasSize(1);
        assertThat(discovered.services().get(0).serviceId()).isEqualTo("baosys-manager");
        assertThat(discovered.services().get(0).suggestedSystemCode()).isEqualTo("MGR");
        assertThat(discovered.services().get(0).suggestedContextPath()).isEqualTo("/baosys-manager");
    }

    @Test
    void roundRobinsInstancesWhenOnlyDiscoveryClientIsAvailable() {
        ServiceInstance i1 = new DefaultServiceInstance("i1", "crm-svc", "10.0.1.1", 8081, false);
        ServiceInstance i2 = new DefaultServiceInstance("i2", "crm-svc", "10.0.1.2", 8082, true);
        DiscoveryClient dc = new StubDiscoveryClient(Map.of("crm-svc", List.of(i1, i2)));
        OutboundEndpointResolver resolver = OutboundEndpointResolver.of(null, dc, new AiOutboundProperties());

        TargetServiceEntity svc = discoveryService("crm-svc", "http", "/crm");
        String first = resolver.resolveBaseUrl(svc).baseUrl();
        String second = resolver.resolveBaseUrl(svc).baseUrl();
        String third = resolver.resolveBaseUrl(svc).baseUrl();

        assertThat(first).isEqualTo("http://10.0.1.1:8081/crm");
        assertThat(second).isEqualTo("https://10.0.1.2:8082/crm");
        assertThat(third).isEqualTo("http://10.0.1.1:8081/crm");
    }

    @Test
    void usesDiscoveryOverridesForLocalDevelopmentWithoutRegistry() {
        AiOutboundProperties props = new AiOutboundProperties();
        props.setDiscoveryOverrides(Map.of("baosys-manager", "http://127.0.0.1:9090"));
        OutboundEndpointResolver resolver = OutboundEndpointResolver.of(null, null, props);

        TargetServiceEntity svc = discoveryService("baosys-manager", "http", "/baosys-manager");
        OutboundEndpointResolver.ResolvedEndpoint resolved = resolver.resolveBaseUrl(svc);

        assertThat(resolved.baseUrl()).isEqualTo("http://127.0.0.1:9090/baosys-manager");
        assertThat(resolved.discoveredInstanceCount()).isEqualTo(1);
        assertThat(resolver.listDiscoveredServices().discoveryAvailable()).isTrue();
    }

    @Test
    void failsWithClearErrorsWhenDiscoveryUnavailableOrNoHealthyInstances() {
        TargetServiceEntity svc = discoveryService("missing-svc", "http", "/api");

        OutboundEndpointResolver noRegistry = OutboundEndpointResolver.staticOnly();
        assertThatThrownBy(() -> noRegistry.resolveBaseUrl(svc))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_503_101");
        assertThat(noRegistry.resolvePreviewBaseUrl(svc)).isEqualTo("lb://missing-svc/api");

        DiscoveryClient emptyDc = new StubDiscoveryClient(Map.of());
        OutboundEndpointResolver emptyResolver = OutboundEndpointResolver.of(
            null,
            emptyDc,
            new AiOutboundProperties()
        );
        assertThatThrownBy(() -> emptyResolver.resolveBaseUrl(svc))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_503_102");
    }

    private static TargetServiceEntity staticService(String baseUrl) {
        return new TargetServiceEntity(
            1L, "MGR_STATIC", "Manager", "MGR", baseUrl,
            TargetAuthMode.USER_JWT_PASSTHROUGH, 5000, true, 1L,
            OffsetDateTime.now(), OffsetDateTime.now()
        );
    }

    private static TargetServiceEntity discoveryService(
        String serviceId,
        String scheme,
        String contextPath
    ) {
        return new TargetServiceEntity(
            2L,
            "MGR_LB",
            "Manager LB",
            "MGR",
            TargetRouteMode.SERVICE_DISCOVERY,
            null,
            serviceId,
            scheme,
            contextPath,
            TargetAuthMode.USER_JWT_PASSTHROUGH,
            null,
            "{}",
            TargetResponseProtocol.BAOSYS_STANDARD,
            null,
            "[]",
            null,
            null,
            5000,
            true,
            1L,
            OffsetDateTime.now(),
            OffsetDateTime.now()
        );
    }

    private static final class StubDiscoveryClient implements DiscoveryClient {

        private final Map<String, List<ServiceInstance>> instances;

        StubDiscoveryClient(Map<String, List<ServiceInstance>> instances) {
            this.instances = instances;
        }

        @Override
        public String description() {
            return "stub";
        }

        @Override
        public List<ServiceInstance> getInstances(String serviceId) {
            return instances.getOrDefault(serviceId, List.of());
        }

        @Override
        public List<String> getServices() {
            return List.copyOf(instances.keySet());
        }
    }

    private static final class StubLoadBalancerClient implements LoadBalancerClient {

        private final Map<String, ServiceInstance> chosen;

        StubLoadBalancerClient(Map<String, ServiceInstance> chosen) {
            this.chosen = chosen;
        }

        @Override
        public <T> T execute(String serviceId, LoadBalancerRequest<T> request) throws IOException {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T execute(
            String serviceId,
            ServiceInstance serviceInstance,
            LoadBalancerRequest<T> request
        ) throws IOException {
            throw new UnsupportedOperationException();
        }

        @Override
        public URI reconstructURI(ServiceInstance instance, URI original) {
            return original;
        }

        @Override
        public ServiceInstance choose(String serviceId) {
            return chosen.get(serviceId);
        }

        @Override
        public <T> ServiceInstance choose(String serviceId, Request<T> request) {
            return chosen.get(serviceId);
        }
    }
}
