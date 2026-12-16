package baosys.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CsrfTokenMasksTest {

    @Test
    void maskProducesUniqueBreachXorTokensDecodableToOriginal() {
        String raw = UUID.randomUUID().toString();
        String first = CsrfTokenMasks.mask(raw);
        String second = CsrfTokenMasks.mask(raw);

        assertThat(first).isNotEqualTo(raw);
        assertThat(first).isNotEqualTo(second);
        assertThat(unmask(first)).isEqualTo(raw);
        assertThat(unmask(second)).isEqualTo(raw);
    }

    @Test
    void rejectsBlankRawTokenAndValidatesCookieValues() {
        assertThatThrownBy(() -> CsrfTokenMasks.mask("   "))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(CsrfTokenMasks.isValidCookieValue(UUID.randomUUID().toString())).isTrue();
        assertThat(CsrfTokenMasks.isValidCookieValue("abc_123-XYZ")).isTrue();
        assertThat(CsrfTokenMasks.isValidCookieValue(null)).isFalse();
        assertThat(CsrfTokenMasks.isValidCookieValue(" ")).isFalse();
        assertThat(CsrfTokenMasks.isValidCookieValue("bad;value")).isFalse();
        assertThat(CsrfTokenMasks.isValidCookieValue("a".repeat(129))).isFalse();
    }

    private static String unmask(String masked) {
        byte[] combined = Base64.getUrlDecoder().decode(masked);
        int length = combined.length / 2;
        byte[] raw = new byte[length];
        for (int i = 0; i < length; i++) {
            raw[i] = (byte) (combined[i] ^ combined[length + i]);
        }
        return new String(raw, StandardCharsets.UTF_8);
    }
}
