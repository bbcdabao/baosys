package baosys.common.resource.security;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.web.TraceIds;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ServletApiSecurityHandlerTest {

    private final ObjectMapper mapper = JsonMapper.builder().build();

    private BearerTokenAuthentication principal() {
        List<org.springframework.security.core.GrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("CAT"));
        return new BearerTokenAuthentication(
            new DefaultOAuth2AuthenticatedPrincipal(Map.of("sub", "user"), authorities),
            new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                "token",
                Instant.now(),
                Instant.now().plusSeconds(60)
            ),
            authorities
        );
    }

    @Test
    void servletPreservesBearerChallengeAndUniformBody() throws Exception {
        var handler = new ServletApiSecurityHandler(mapper);
        var request = new MockHttpServletRequest();
        request.addHeader(TraceIds.HEADER_NAME, "security-trace");
        var unauthorized = new MockHttpServletResponse();
        handler.commence(request, unauthorized, new InvalidBearerTokenException("invalid token"));
        assertThat(unauthorized.getHeader("WWW-Authenticate")).contains("invalid_token");
        assertThat(unauthorized.getStatus()).isEqualTo(401);
        assertBody(unauthorized.getContentAsString(), "UNAUTHORIZED", "security-trace");
        var forbidden = new MockHttpServletResponse();
        try {
            SecurityContextHolder.getContext().setAuthentication(principal());
            request.setUserPrincipal(principal());
            handler.handle(request, forbidden, new AccessDeniedException("secret"));
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(forbidden.getHeader("WWW-Authenticate")).contains("insufficient_scope");
        assertThat(forbidden.getStatus()).isEqualTo(403);
        assertBody(forbidden.getContentAsString(), "FORBIDDEN", "security-trace");
    }

    private void assertBody(String body, String code, String trace) throws Exception {
        var json = mapper.readTree(body);
        assertThat(json.get("code").asString()).isEqualTo(code);
        assertThat(json.get("traceId").asString()).isEqualTo(trace);
        assertThat(json.hasNonNull("timestamp")).isTrue();
        assertThat(body).doesNotContain("secret");
    }
}
