package baosys.ai.infra.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SensitiveSlotVaultTest {

    private static SensitiveSlotVault newVault() {
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        return new SensitiveSlotVault(new AesGcmCryptoService(props));
    }

    @Test
    void isolatesByAccountAndSessionAndClearsImmediately() {
        SensitiveSlotVault vault = newVault();

        vault.put(101L, "s1", "pass", "TopSecret123!");
        assertThat(vault.get(101L, "s1", "pass")).isEqualTo("TopSecret123!");
        assertThat(vault.get(202L, "s1", "pass")).isNull();
        assertThat(vault.get(101L, "s2", "pass")).isNull();

        vault.clearSession(101L, "s1");
        assertThat(vault.get(101L, "s1", "pass")).isNull();
        assertThat(vault.getAllForSession(101L, "s1")).isEmpty();
    }

    @Test
    void issuesScopedTicketsResolvesSafelyAndDestroysOnConsumeOrClear() {
        SensitiveSlotVault vault = newVault();

        String ticket = vault.putForTicket(101L, "sess-1", "password", "MyP@ssw0rd!");
        assertThat(ticket).startsWith(SensitiveSlotVault.TICKET_PREFIX);
        assertThat(SensitiveSlotVault.isVaultTicket(ticket)).isTrue();
        assertThat(vault.hasValidTicket(101L, "sess-1", ticket)).isTrue();
        assertThat(vault.hasValidTicket(202L, "sess-1", ticket)).isFalse();
        assertThat(vault.hasValidTicket(101L, "sess-2", ticket)).isFalse();

        // 批量非消费解封用于支持 409 回退重试
        SensitiveSlotVault.TicketResolutionResult resolved = vault.resolveSlotTickets(
            101L,
            "sess-1",
            Map.of("username", "demo_ops", "password", ticket),
            false
        );
        assertThat(resolved.hasExpiredTickets()).isFalse();
        assertThat(resolved.resolvedValues()).containsEntry("username", "demo_ops");
        assertThat(resolved.resolvedValues()).containsEntry("password", "MyP@ssw0rd!");
        assertThat(vault.hasValidTicket(101L, "sess-1", ticket)).isTrue();

        // 一次性消费后立即销毁
        assertThat(vault.consumeTicket(101L, "sess-1", ticket)).isEqualTo("MyP@ssw0rd!");
        assertThat(vault.consumeTicket(101L, "sess-1", ticket)).isNull();
        assertThat(vault.hasValidTicket(101L, "sess-1", ticket)).isFalse();

        // 过期或无效票据返回明确错误
        SensitiveSlotVault.TicketResolutionResult expired = vault.resolveSlotTickets(
            101L,
            "sess-1",
            Map.of("password", ticket),
            false
        );
        assertThat(expired.hasExpiredTickets()).isTrue();
        assertThat(expired.expiredErrors()).containsKey("password");

        // 重复录入同槽位会自动清理旧票据，clearSession 统一焚毁
        String t1 = vault.putForTicket(101L, "sess-1", "password", "First1!");
        String t2 = vault.putForTicket(101L, "sess-1", "password", "Second2!");
        assertThat(vault.hasValidTicket(101L, "sess-1", t1)).isFalse();
        assertThat(vault.hasValidTicket(101L, "sess-1", t2)).isTrue();
        vault.clearSession(101L, "sess-1");
        assertThat(vault.hasValidTicket(101L, "sess-1", t2)).isFalse();
    }
}
