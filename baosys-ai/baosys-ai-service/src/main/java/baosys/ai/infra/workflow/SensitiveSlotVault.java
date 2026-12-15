package baosys.ai.infra.workflow;

import baosys.ai.infra.crypto.AesGcmCryptoService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 敏感槽位（如创建账户初始密码）短时加密内存保险箱。
 *
 * <p>敏感明文绝不持久化到 PostgreSQL、消息表或审计表，仅在服务端内存以 AES-256-GCM 密文暂存，
 * 默认 10 分钟 TTL 过期自动清理，工作流执行完成、取消或会话删除时立即焚毁。</p>
 */
@Component
public class SensitiveSlotVault {

    private static final long DEFAULT_TTL_SECONDS = 600L;

    private final AesGcmCryptoService cryptoService;
    private final ConcurrentHashMap<String, EncryptedEntry> entries = new ConcurrentHashMap<>();

    public SensitiveSlotVault(AesGcmCryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    public void put(long accountId, String sessionUuid, String slotKey, String plaintext) {
        evictExpired();
        String ciphertext = cryptoService.encrypt(plaintext);
        if (ciphertext == null) {
            return;
        }
        entries.put(
            key(accountId, sessionUuid, slotKey),
            new EncryptedEntry(ciphertext, Instant.now().plusSeconds(DEFAULT_TTL_SECONDS))
        );
    }

    public String get(long accountId, String sessionUuid, String slotKey) {
        String composite = key(accountId, sessionUuid, slotKey);
        EncryptedEntry entry = entries.get(composite);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            entries.remove(composite);
            return null;
        }
        return cryptoService.decrypt(entry.ciphertext());
    }

    public boolean contains(long accountId, String sessionUuid, String slotKey) {
        return get(accountId, sessionUuid, slotKey) != null;
    }

    public Map<String, Object> getAllForSession(long accountId, String sessionUuid) {
        evictExpired();
        String prefix = sessionPrefix(accountId, sessionUuid);
        Map<String, Object> result = new LinkedHashMap<>();
        Instant now = Instant.now();
        for (Map.Entry<String, EncryptedEntry> entry : entries.entrySet()) {
            if (entry.getKey().startsWith(prefix)) {
                if (entry.getValue().expiresAt().isBefore(now)) {
                    entries.remove(entry.getKey());
                } else {
                    String slotKey = entry.getKey().substring(prefix.length());
                    result.put(slotKey, cryptoService.decrypt(entry.getValue().ciphertext()));
                }
            }
        }
        return result;
    }

    public void clearSlot(long accountId, String sessionUuid, String slotKey) {
        entries.remove(key(accountId, sessionUuid, slotKey));
    }

    public void clearSession(long accountId, String sessionUuid) {
        String prefix = sessionPrefix(accountId, sessionUuid);
        entries.keySet().removeIf(k -> k.startsWith(prefix));
    }

    private void evictExpired() {
        Instant now = Instant.now();
        entries.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }

    private static String sessionPrefix(long accountId, String sessionUuid) {
        return accountId + ":" + sessionUuid + ":";
    }

    private static String key(long accountId, String sessionUuid, String slotKey) {
        return sessionPrefix(accountId, sessionUuid) + slotKey;
    }

    private record EncryptedEntry(String ciphertext, Instant expiresAt) {}
}
