package baosys.manager.app.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import baosys.common.security.TokenCookies;
import baosys.manager.app.services.BrowserAuthAppService;
import baosys.manager.infra.security.SharedLoginProperties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class SharedLoginControllerCsrfTest {

    private final SharedLoginController controller = new SharedLoginController(
        mock(BrowserAuthAppService.class),
        new SharedLoginProperties("http://localhost:8080")
    );

    @Test
    void issuesHttpOnlySameSiteLaxCookieAndMaskedTokenWhenMissing() {
        var response = controller.csrf(null);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
            .isNotNull()
            .startsWith(TokenCookies.CSRF_COOKIE_NAME + "=")
            .contains("Path=/")
            .contains("HttpOnly")
            .contains("SameSite=Lax");

        String rawCookie = extractCookieValue(setCookie);
        var body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.headerName()).isEqualTo(TokenCookies.CSRF_HEADER_NAME);
        assertThat(body.parameterName()).isEqualTo(TokenCookies.CSRF_PARAMETER_NAME);
        assertThat(body.token()).isNotBlank().isNotEqualTo(rawCookie);
    }

    @Test
    void reusesValidCookieWithoutResettingSetCookieAndRotatesMask() {
        String existing = UUID.randomUUID().toString();

        var first = controller.csrf(existing);
        var second = controller.csrf(existing);

        assertThat(first.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(second.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(first.getBody().token()).isNotBlank().isNotEqualTo(existing);
        assertThat(second.getBody().token()).isNotBlank().isNotEqualTo(first.getBody().token());
    }

    @Test
    void replacesInvalidCookieValueWithFreshToken() {
        var response = controller.csrf("invalid;cookie");

        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).isNotNull().startsWith(TokenCookies.CSRF_COOKIE_NAME + "=");
        assertThat(extractCookieValue(setCookie)).isNotEqualTo("invalid;cookie");
    }

    private static String extractCookieValue(String setCookie) {
        int start = setCookie.indexOf('=') + 1;
        int end = setCookie.indexOf(';');
        return end > start ? setCookie.substring(start, end) : setCookie.substring(start);
    }
}
