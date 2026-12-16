package baosys.managerweb.security;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.security.CsrfTokenMasks;
import baosys.common.security.TokenCookies;
import baosys.common.security.token.JwtConstants;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * 验证默认内部共享 Cookie 网关模式（baosys.security.gateway.browser-oauth2-enabled=false）在开启 CSRF 时的认证与防护行为。
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = { "baosys.security.gateway.csrf-enabled=true" }
)
@AutoConfigureWebTestClient
@Import(GatewaySharedCookieCsrfIntegrationTest.Tokens.class)
class GatewaySharedCookieCsrfIntegrationTest {

    private static final AtomicReference<String> FORWARDED_AUTH = new AtomicReference<>();
    private static final DisposableServer UPSTREAM = HttpServer.create()
        .host("127.0.0.1")
        .port(0)
        .handle((request, response) -> {
            if ("/baosys-manager/v1/browser-auth/csrf".equals(request.uri())) {
                String raw = UUID.randomUUID().toString();
                String cookie = ResponseCookie.from(TokenCookies.CSRF_COOKIE_NAME, raw)
                    .httpOnly(true)
                    .sameSite("Lax")
                    .path("/")
                    .build()
                    .toString();
                String body =
                    "{\"headerName\":\"" +
                    TokenCookies.CSRF_HEADER_NAME +
                    "\",\"parameterName\":\"" +
                    TokenCookies.CSRF_PARAMETER_NAME +
                    "\",\"token\":\"" +
                    CsrfTokenMasks.mask(raw) +
                    "\"}";
                return response
                    .status(200)
                    .header("Content-Type", "application/json")
                    .header("Cache-Control", "no-store")
                    .header("Set-Cookie", cookie)
                    .sendString(Mono.just(body));
            }
            FORWARDED_AUTH.set(request.requestHeaders().get("Authorization"));
            return response.status(204).send();
        })
        .bindNow();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("MANAGER_SERVICE_URL", () -> "http://127.0.0.1:" + UPSTREAM.port());
    }

    @AfterAll
    static void stop() {
        UPSTREAM.disposeNow();
    }

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void sharedCookieAuthenticatesWithoutGatewaySessionAndRespectsPermissions() {
        webTestClient
            .get()
            .uri("/api/baosys-manager/v1/users")
            .cookie("BAOSYS_ACCESS_TOKEN", "user-token")
            .exchange()
            .expectStatus()
            .isNoContent();
        assertThat(FORWARDED_AUTH.get()).isEqualTo("Bearer user-token");
        webTestClient
            .get()
            .uri("/api/baosys-manager/v1/users")
            .cookie("BAOSYS_ACCESS_TOKEN", "invalid")
            .exchange()
            .expectStatus()
            .isUnauthorized();
        webTestClient
            .get()
            .uri("/api/baosys-manager/v1/users")
            .cookie("BAOSYS_ACCESS_TOKEN", "api-without-entry")
            .exchange()
            .expectStatus()
            .isForbidden();
        webTestClient
            .get()
            .uri("/api/baosys-manager/v1/users")
            .cookie("BAOSYS_ACCESS_TOKEN", "user-token")
            .headers(headers -> headers.setBearerAuth("invalid"))
            .exchange()
            .expectStatus()
            .isUnauthorized();
    }

    @Test
    void sharedCookieWritesRequireCsrfAndPublicLoginIgnoresExpiredAccessCookie() {
        webTestClient
            .delete()
            .uri("/api/baosys-manager/v1/users/12")
            .cookie("BAOSYS_ACCESS_TOKEN", "user-token")
            .exchange()
            .expectStatus()
            .isForbidden();
        var csrf = webTestClient
            .get()
            .uri("/api/baosys-manager/v1/browser-auth/csrf")
            .exchange()
            .expectBody(CsrfResponse.class)
            .returnResult();
        String csrfCookieValue = csrf
            .getResponseCookies()
            .getFirst(TokenCookies.CSRF_COOKIE_NAME)
            .getValue();
        webTestClient
            .delete()
            .uri("/api/baosys-manager/v1/users/12")
            .cookie("BAOSYS_ACCESS_TOKEN", "user-token")
            .cookie(TokenCookies.CSRF_COOKIE_NAME, csrfCookieValue)
            .header(csrf.getResponseBody().headerName(), csrf.getResponseBody().token())
            .exchange()
            .expectStatus()
            .isNoContent();
        for (String endpoint : List.of("login", "refresh", "logout")) {
            webTestClient
                .post()
                .uri("/api/baosys-manager/v1/browser-auth/" + endpoint)
                .headers(headers -> headers.setBearerAuth("user-token"))
                .exchange()
                .expectStatus()
                .isForbidden();
            webTestClient
                .post()
                .uri("/api/baosys-manager/v1/browser-auth/" + endpoint)
                .cookie("BAOSYS_ACCESS_TOKEN", "invalid")
                .cookie(TokenCookies.CSRF_COOKIE_NAME, csrfCookieValue)
                .header(csrf.getResponseBody().headerName(), csrf.getResponseBody().token())
                .exchange()
                .expectStatus()
                .isNoContent();
        }
    }

    record CsrfResponse(String headerName, String parameterName, String token) {}

    @TestConfiguration(proxyBeanMethods = false)
    static class Tokens {

        @Bean
        @Primary
        ReactiveJwtDecoder testReactiveJwtDecoder() {
            return token ->
                "invalid".equals(token)
                    ? Mono.error(new BadJwtException("Invalid token"))
                    : Mono.just(
                          Jwt.withTokenValue(token)
                              .header("alg", "RS256")
                              .subject("1")
                              .issuer("auth-server")
                              .issuedAt(Instant.now())
                              .expiresAt(Instant.now().plusSeconds(300))
                              .claim(
                                  JwtConstants.PERMISSIONS_CLAIM,
                                  "api-without-entry".equals(token)
                                      ? List.of("MGR:user:list")
                                      : List.of("MGR")
                              )
                              .build()
                      );
        }
    }
}
