package baosys.ai.infra.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class SensitiveSlotVaultTest {

    @Test
    void isolatesByAccountAndSessionAndClearsImmediately() {
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        SensitiveSlotVault vault = new SensitiveSlotVault(new AesGcmCryptoService(props));

        vault.put(101L, "s1", "pass", "TopSecret123!");
        assertThat(vault.get(101L, "s1", "pass")).isEqualTo("TopSecret123!");
        assertThat(vault.get(202L, "s1", "pass")).isNull();
        assertThat(vault.get(101L, "s2", "pass")).isNull();

        vault.clearSession(101L, "s1");
        assertThat(vault.get(101L, "s1", "pass")).isNull();
        assertThat(vault.getAllForSession(101L, "s1")).isEmpty();
    }
}
