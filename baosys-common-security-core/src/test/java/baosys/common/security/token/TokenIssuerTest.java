package baosys.common.security.token;

import static org.assertj.core.api.Assertions.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class TokenIssuerTest {

    private final TokenIssuer issuer = new TokenIssuer(parameters -> new Jwt(
        "encoded",
        parameters.getClaims().getIssuedAt(),
        parameters.getClaims().getExpiresAt(),
        parameters.getJwsHeader().getHeaders(),
        parameters.getClaims().getClaims()
    ));

    @Test
    void accessTokenUsesBusinessContractAndCallerLifetime() {
        var now = Instant.now();
        var subject = new TokenIssuer.AccessTokenSubject(
            "100",
            Long.MAX_VALUE,
            "client",
            List.of("MGR:z", "MGR", "MGR")
        );
        var token = issuer.issueAccessToken("https://issuer.example", subject, now, now.plusSeconds(60));
        assertThat(token.getHeaders())
            .containsEntry("typ", JwtConstants.ACCESS_TOKEN_TYPE)
            .containsEntry("alg", org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.RS256);
        assertThat(token.getClaims())
            .doesNotContainKey("scope")
            .containsEntry("sub", "100")
            .containsEntry(JwtConstants.CLIENT_ID_CLAIM, "client")
            .containsEntry(JwtConstants.ACCOUNT_ID_CLAIM, Long.toString(Long.MAX_VALUE))
            .containsEntry(JwtConstants.PERMISSIONS_CLAIM, List.of("MGR", "MGR:z"));
        assertThat(token.getIssuer().toString()).isEqualTo("https://issuer.example");
        assertThat(token.getAudience()).containsExactly(JwtConstants.ACCESS_TOKEN_AUDIENCE);
        assertThat(token.getExpiresAt()).isEqualTo(now.plusSeconds(60));
        assertThat(issuer.issueAccessToken("https://issuer.example", subject, now, now.plusSeconds(60)).getId())
            .isNotEqualTo(token.getId());
    }

    @Test
    void cannotIssueAnAccessTokenWithoutAValidAccount() {
        for (long accountId : new long[] {0, -1, Long.MIN_VALUE}) {
            assertThatThrownBy(() -> new TokenIssuer.AccessTokenSubject("100", accountId, "client", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void refreshTokensAreRandomOpaqueValuesWithExplicitExpiry() {
        var now = Instant.now();
        var first = issuer.issueRefreshToken(now, now.plusSeconds(600));
        var second = issuer.issueRefreshToken(now, now.plusSeconds(600));
        assertThat(second.getTokenValue()).isNotEqualTo(first.getTokenValue());
        assertThat(Base64.getUrlDecoder().decode(first.getTokenValue())).hasSize(96);
        assertThat(first.getIssuedAt()).isEqualTo(now);
        assertThat(first.getExpiresAt()).isEqualTo(now.plusSeconds(600));
        assertThatThrownBy(() -> issuer.issueRefreshToken(now, now))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesNullAndDuplicatePermissions() {
        assertThat(new TokenIssuer.AccessTokenSubject("100", 1L, "client", null).permissions()).isEmpty();
        assertThat(
            new TokenIssuer.AccessTokenSubject("100", 1L, "client", Arrays.asList("MGR:z", null, "MGR", "MGR"))
                .permissions()
        ).containsExactly("MGR", "MGR:z");
    }
}
