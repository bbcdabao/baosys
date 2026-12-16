package baosys.common.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.security.CsrfTokenMasks;
import baosys.common.security.TokenCookies;
import baosys.common.security.token.JwtConstants;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.autoconfigure.web.reactive.ReactiveWebSecurityAutoConfiguration;
import org.springframework.boot.webflux.autoconfigure.HttpHandlerAutoConfiguration;
import org.springframework.boot.webflux.autoconfigure.WebFluxAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

class GatewaySecurityConfigTest {

    private final ReactiveWebApplicationContextRunner runner =
        new ReactiveWebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    WebFluxAutoConfiguration.class,
                    HttpHandlerAutoConfiguration.class,
                    ReactiveWebSecurityAutoConfiguration.class
                )
            )
            .withUserConfiguration(GatewayApp.class);

    @Test
    void nonPublicActuatorEndpointsRequireAuthenticationWithoutSystemPermission() {
        runner
            .withPropertyValues(
                "baosys.security.gateway.permit-all-paths[0]=/actuator/health/**",
                "baosys.security.gateway.permit-all-paths[1]=/actuator/info"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                var client = WebTestClient.bindToApplicationContext(context).build();

                client.get().uri("/actuator/health/readiness").exchange().expectStatus().isOk();
                client.get().uri("/actuator/info").exchange().expectStatus().isOk();

                for (String path : List.of("/actuator/metrics", "/actuator/gateway/routes")) {
                    client
                        .get()
                        .uri(path)
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .exists("WWW-Authenticate")
                        .expectBody()
                        .jsonPath("$.code")
                        .isEqualTo("UNAUTHORIZED");

                    client
                        .get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth("invalid"))
                        .exchange()
                        .expectStatus()
                        .isUnauthorized()
                        .expectHeader()
                        .value("WWW-Authenticate", value -> assertThat(value).contains("invalid_token"));

                    client
                        .get()
                        .uri(path)
                        .headers(headers -> headers.setBearerAuth("no-permissions"))
                        .exchange()
                        .expectStatus()
                        .isOk();
                }
            });
    }

    @Test
    void explicitActuatorAccessRuleOverridesDefaultAuthenticatedRule() {
        runner
            .withPropertyValues(
                "baosys.security.gateway.access-rules[0].path=/actuator/gateway/**",
                "baosys.security.gateway.access-rules[0].permission=OPS"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                var client = WebTestClient.bindToApplicationContext(context).build();

                client
                    .get()
                    .uri("/actuator/gateway/routes")
                    .headers(headers -> headers.setBearerAuth("no-permissions"))
                    .exchange()
                    .expectStatus()
                    .isForbidden();

                client
                    .get()
                    .uri("/actuator/gateway/routes")
                    .headers(headers -> headers.setBearerAuth("ops-user"))
                    .exchange()
                    .expectStatus()
                    .isOk();

                client
                    .get()
                    .uri("/api/unconfigured")
                    .headers(headers -> headers.setBearerAuth("ops-user"))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
            });
    }

    @Test
    void trimsConfiguredRulePermissionAndValidatesManagerIssuedCsrfToken() {
        runner
            .withPropertyValues(
                "baosys.security.gateway.csrf-enabled=true",
                "baosys.security.gateway.access-rules[0].path= /actuator/gateway/** ",
                "baosys.security.gateway.access-rules[0].permission= OPS ",
                "baosys.security.gateway.access-rules[1].path=/api/demo/**",
                "baosys.security.gateway.access-rules[1].permission=OPS"
            )
            .run(context -> {
                assertThat(context).hasNotFailed();
                var client = WebTestClient.bindToApplicationContext(context).build();

                client
                    .get()
                    .uri("/actuator/gateway/routes")
                    .headers(headers -> headers.setBearerAuth("ops-user"))
                    .exchange()
                    .expectStatus()
                    .isOk();

                String rawToken = UUID.randomUUID().toString();
                String maskedToken = CsrfTokenMasks.mask(rawToken);

                // 缺少 CSRF 时拒绝 Cookie 认证的写请求。
                client
                    .post()
                    .uri("/api/demo/write")
                    .cookie(TokenCookies.ACCESS_COOKIE_NAME, "ops-user")
                    .exchange()
                    .expectStatus()
                    .isForbidden();

                // 携带 Manager 同源算法生成的 BAOSYS-XSRF-TOKEN 与掩码请求头时放行。
                client
                    .post()
                    .uri("/api/demo/write")
                    .cookie(TokenCookies.ACCESS_COOKIE_NAME, "ops-user")
                    .cookie(TokenCookies.CSRF_COOKIE_NAME, rawToken)
                    .header(TokenCookies.CSRF_HEADER_NAME, maskedToken)
                    .exchange()
                    .expectStatus()
                    .isOk();

                // 掩码被篡改时拒绝。
                client
                    .post()
                    .uri("/api/demo/write")
                    .cookie(TokenCookies.ACCESS_COOKIE_NAME, "ops-user")
                    .cookie(TokenCookies.CSRF_COOKIE_NAME, rawToken)
                    .header(TokenCookies.CSRF_HEADER_NAME, "tampered")
                    .exchange()
                    .expectStatus()
                    .isForbidden();
            });
    }

    @Test
    void rejectsInvalidCsrfCookieNameWhenCsrfEnabled() {
        runner
            .withPropertyValues(
                "baosys.security.gateway.csrf-enabled=true",
                "baosys.security.gateway.csrf-cookie-name=bad cookie"
            )
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsBlankAccessRulePathAndBlankPermitAllEntryAtStartup() {
        runner
            .withPropertyValues("baosys.security.gateway.access-rules[0].path=   ")
            .run(context -> assertThat(context).hasFailed());

        runner
            .withPropertyValues("baosys.security.gateway.permit-all-paths[0]=   ")
            .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableGatewaySecurity
    static class GatewayApp {

        @Bean
        ReactiveJwtDecoder jwtDecoder() {
            return token -> {
                if ("invalid".equals(token)) {
                    return Mono.error(new BadJwtException("Invalid token"));
                }
                Instant now = Instant.now();
                List<String> permissions = "ops-user".equals(token) ? List.of("OPS") : List.of();
                return Mono.just(
                    Jwt.withTokenValue(token)
                        .header("alg", "RS256")
                        .subject("1")
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(300))
                        .claim(JwtConstants.PERMISSIONS_CLAIM, permissions)
                        .build()
                );
            };
        }

        @Bean
        StubEndpoints stubEndpoints() {
            return new StubEndpoints();
        }
    }

    @RestController
    static class StubEndpoints {

        @GetMapping({
            "/actuator/health/readiness",
            "/actuator/info",
            "/actuator/metrics",
            "/actuator/gateway/routes",
            "/api/unconfigured"
        })
        Mono<String> ok() {
            return Mono.just("ok");
        }

        @PostMapping("/api/demo/write")
        Mono<String> write() {
            return Mono.just("written");
        }
    }
}
