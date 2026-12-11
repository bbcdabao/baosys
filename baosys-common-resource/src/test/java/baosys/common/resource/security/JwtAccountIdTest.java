package baosys.common.resource.security;

import static org.assertj.core.api.Assertions.*;

import baosys.common.security.token.JwtConstants;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

class JwtAccountIdTest {
    @Test
    void preservesTheEntirePositiveBigintRange() {
        for (long id : new long[] {1, 9007199254740993L, Long.MAX_VALUE}) {
            assertThat(JwtAccountId.require(token(Long.toString(id)))).isEqualTo(id);
        }
    }

    @Test
    void rejectsMissingClaimWithoutUsingTheSessionSubject() {
        assertInvalid(token(null));
    }

    @Test
    void rejectsCoercionNonCanonicalValuesAndOverflow() {
        for (Object claim : List.of(
            "", " ", " 1", "1 ", "1\n", "0", "-1", "+1", "01", "1.0", "1e3", "１", "١",
            "9223372036854775808", "1".repeat(100), 1, 1L, 1.0, true, List.of("1"), Map.of("id", "1")
        )) {
            assertInvalid(token(claim));
        }
    }

    private void assertInvalid(Jwt token) {
        assertThatThrownBy(() -> JwtAccountId.require(token))
            .isInstanceOfSatisfying(InvalidBearerTokenException.class, exception ->
                assertThat(exception.getError().getErrorCode()).isEqualTo("invalid_token"))
            .hasMessageContaining("refresh");
    }

    private Jwt token(Object accountId) {
        var builder = Jwt.withTokenValue("test").header("alg", "RS256").subject("123");
        if (accountId != null) builder.claim(JwtConstants.ACCOUNT_ID_CLAIM, accountId);
        return builder.build();
    }
}
