package baosys.aiweb;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;

/**
 * 验证 AI 网关上下文启动、路由表加载、SPA 路径托管与公开探针基线。
 */
@Import(AiWebApplicationTest.StubJwtConfig.class)
@SpringBootTest(
    classes = AiWebApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=",
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri="
    }
)
class AiWebApplicationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private Environment environment;

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void loadsGatewayRoutesAndSharedOperationalBaseline() {
        assertThat(environment.getProperty("baosys.spa.base-path")).isEqualTo("/baosys-ai");
        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("management.endpoints.web.exposure.include"))
            .isEqualTo("health,info,metrics,gateway");

        List<String> routeIds = routeLocator.getRoutes().map(Route::getId).collectList().block();
        assertThat(routeIds).contains("baosys-manager", "baosys-ai");
    }

    @Test
    void servesSpaRoutesAndHealthProbeWhileGuardingApi() {
        WebTestClient client = WebTestClient.bindToServer()
            .baseUrl("http://localhost:" + port)
            .build();

        client.get().uri("/baosys-ai?tab=chat")
            .exchange()
            .expectStatus().isPermanentRedirect()
            .expectHeader().valueEquals("Location", "/baosys-ai/?tab=chat");

        client.get().uri("/baosys-ai/")
            .accept(MediaType.TEXT_HTML)
            .exchange()
            .expectStatus().isOk()
            .expectHeader().contentTypeCompatibleWith(MediaType.TEXT_HTML)
            .expectHeader().valueEquals("Cache-Control", "no-cache")
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("<div id=\"app\"></div>"));

        client.get().uri("/actuator/health/readiness")
            .exchange()
            .expectStatus().isOk()
            .expectBody(String.class)
            .value(body -> assertThat(body).contains("\"status\":\"UP\""));

        client.get().uri("/api/baosys-ai/v1/models")
            .exchange()
            .expectStatus().isUnauthorized();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class StubJwtConfig {

        @Bean
        ReactiveJwtDecoder reactiveJwtDecoder() {
            return token -> Mono.error(new BadJwtException("stub"));
        }
    }
}
