package baosys.ai.infra.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;

class AesGcmCryptoServiceTest {

    @Test
    void encryptsDecryptsAndMasksSecrets() {
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        AesGcmCryptoService crypto = new AesGcmCryptoService(props);

        String secret = "sk-dashscope-1234567890abcdef";
        String first = crypto.encrypt(secret);
        String second = crypto.encrypt(secret);

        assertThat(first).startsWith("v1:").isNotEqualTo(second);
        assertThat(crypto.decrypt(first)).isEqualTo(secret);
        assertThat(crypto.decrypt(second)).isEqualTo(secret);
        assertThat(crypto.maskSecret(secret)).isEqualTo("sk-d****cdef");
        assertThat(crypto.maskSecret("short")).isEqualTo("******");
        assertThat(crypto.encrypt("  ")).isNull();
        assertThat(crypto.decrypt(null)).isNull();
    }

    @Test
    void rejectsInvalidMasterKeyLength() {
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[16]));
        assertThatThrownBy(() -> new AesGcmCryptoService(props))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("32 bytes");
    }
}
