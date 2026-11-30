package baosys.managerweb.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.server.RequestPredicates;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * Real Netty sockets distinguish inbound URI restoration from downstream headers.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = { "server.address=127.0.0.1", "GATEWAY_TRUSTED_PROXIES=127\\.0\\.0\\.1" })
@Import(GatewayForwardingIntegrationTest.ObservationConfiguration.class)
class GatewayForwardingIntegrationTest {
    private static final AtomicReference<HttpHeaders> HEADERS = new AtomicReference<>();
    private static final AtomicReference<String> PATH = new AtomicReference<>();
    private static final DisposableServer DOWNSTREAM = HttpServer.create().host("127.0.0.1").port(0)
        .handle((request, response) -> {
            var headers = new HttpHeaders();
            request.requestHeaders().forEach(entry -> headers.add(entry.getKey(), entry.getValue()));
            HEADERS.set(headers);
            PATH.set(request.uri());
            return response.status(204).send();
        }).bindNow();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void downstream(DynamicPropertyRegistry registry) {
        registry.add("MANAGER_SERVICE_URL", () -> "http://127.0.0.1:" + DOWNSTREAM.port());
    }

    @AfterAll
    static void stopDownstream() {
        DOWNSTREAM.disposeNow();
    }

    @Test
    void trustedProxyRestoresTheInboundUriAndClientAddress() {
        client().get().uri("/proxy-observation").headers(this::proxyHeaders).exchange()
            .expectStatus().isOk().expectBody()
            .jsonPath("$.uri").isEqualTo("https://manager.example.test:8443/proxy-observation")
            .jsonPath("$.remote").isEqualTo("203.0.113.42");
    }

    @Test
    void sanitizedProxyHeadersReachServiceWithoutRegenerationOrApiPrefix() {
        client().get().uri("/api/baosys-manager/v1/browser-auth/probe")
            .headers(this::proxyHeaders).exchange().expectStatus().isNoContent();

        assertThat(PATH.get()).isEqualTo("/baosys-manager/v1/browser-auth/probe");
        assertThat(HEADERS.get().get("X-Forwarded-For")).containsExactly("203.0.113.42");
        assertThat(HEADERS.get().get("X-Forwarded-Host")).containsExactly("manager.example.test:8443");
        assertThat(HEADERS.get().get("X-Forwarded-Proto")).containsExactly("https");
        assertThat(HEADERS.get().get("X-Forwarded-Port")).containsExactly("8443");
        assertThat(HEADERS.get().getFirst("Forwarded")).isNull();
        assertThat(HEADERS.get().getFirst("X-Forwarded-Prefix")).isNull();
    }

    @Test
    void localRequestsWithoutProxyHeadersRemainHttp() {
        client().get().uri("/proxy-observation").exchange().expectStatus().isOk().expectBody()
            .jsonPath("$.uri").isEqualTo("http://127.0.0.1:" + port + "/proxy-observation")
            .jsonPath("$.remote").isEqualTo("127.0.0.1");
    }

    private WebTestClient client() {
        return WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).build();
    }

    private void proxyHeaders(HttpHeaders headers) {
        headers.set("X-Forwarded-For", "203.0.113.42");
        headers.set("X-Forwarded-Host", "manager.example.test:8443");
        headers.set("X-Forwarded-Proto", "https");
        headers.set("X-Forwarded-Port", "8443");
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ObservationConfiguration {
        @Bean
        RouterFunction<ServerResponse> observation() {
            return RouterFunctions.route(RequestPredicates.GET("/proxy-observation"), request ->
                ServerResponse.ok().bodyValue(Map.of(
                    "uri", request.uri().toString(),
                    "remote", request.remoteAddress().orElseThrow().getHostString())));
        }
    }
}
