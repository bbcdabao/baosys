package baosys.ai.infra.workflow;

import baosys.ai.infra.crypto.AesGcmCryptoService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * 敏感槽位（如创建账户初始密码）短时加密内存保险箱。
 *
 * <p>敏感明文绝不持久化到 PostgreSQL、消息表、审计表或 LangGraph Checkpointer，
 * 仅在服务端内存以 AES-256-GCM 密文暂存，默认 10 分钟 TTL 过期自动清理。
 * 同时支持传统按槽位键存取以及面向 LangGraph 的一次性匿名票据（{@code vault://tk_...}）模式，
 * 工作流执行完成、取消或会话删除时立即焚毁。</p>
 */
@Component
public class SensitiveSlotVault {

    public static final String TICKET_PREFIX = "vault://tk_";
    private static final long DEFAULT_TTL_SECONDS = 600L;

    private final AesGcmCryptoService cryptoService;
    private final ConcurrentHashMap<String, EncryptedEntry> entries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TicketEntry> tickets = new ConcurrentHashMap<>();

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

    /**
     * 将敏感明文加密存入内存保险箱，并返回可安全传入 LangGraph State 的一次性匿名票据。
     *
     * <p>同一账户、会话、槽位重复录入时会自动清理旧票据，避免残留。</p>
     */
    public String putForTicket(long accountId, String sessionUuid, String slotKey, String plaintext) {
        evictExpired();
        String ciphertext = cryptoService.encrypt(plaintext);
        if (ciphertext == null) {
            return null;
        }
        // 清理同一槽位历史票据，确保同槽位仅保留最新有效密文。
        tickets.entrySet().removeIf(e ->
            e.getValue().accountId() == accountId
                && e.getValue().sessionUuid().equals(sessionUuid)
                && e.getValue().slotKey().equals(slotKey)
        );
        String ticket = TICKET_PREFIX + UUID.randomUUID().toString().replace("-", "");
        tickets.put(
            ticket,
            new TicketEntry(
                accountId,
                sessionUuid,
                slotKey,
                ciphertext,
                Instant.now().plusSeconds(DEFAULT_TTL_SECONDS)
            )
        );
        return ticket;
    }

    /**
     * 判断给定值是否为安全保险箱票据占位符。
     */
    public static boolean isVaultTicket(Object value) {
        return value instanceof String s && s.startsWith(TICKET_PREFIX) && s.length() > TICKET_PREFIX.length();
    }

    /**
     * 严格校验账户与会话归属后解封票据明文，并在解封后立即焚毁（一次性即焚）。
     */
    public String consumeTicket(long accountId, String sessionUuid, String ticket) {
        if (!isVaultTicket(ticket)) {
            return null;
        }
        TicketEntry entry = tickets.remove(ticket);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            return null;
        }
        if (entry.accountId() != accountId || !entry.sessionUuid().equals(sessionUuid)) {
            return null;
        }
        return cryptoService.decrypt(entry.ciphertext());
    }

    /**
     * 严格校验账户与会话归属后解封票据明文但不立即销毁（用于多步执行失败回退重试场景；
     * 调用方须在执行成功或取消时调用 {@link #clearSession} 统一销毁）。
     */
    public String resolveTicket(long accountId, String sessionUuid, String ticket) {
        if (!isVaultTicket(ticket)) {
            return null;
        }
        TicketEntry entry = tickets.get(ticket);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            tickets.remove(ticket);
            return null;
        }
        if (entry.accountId() != accountId || !entry.sessionUuid().equals(sessionUuid)) {
            return null;
        }
        return cryptoService.decrypt(entry.ciphertext());
    }

    /**
     * 校验票据是否仍归属当前账户与会话且未过期。
     */
    public boolean hasValidTicket(long accountId, String sessionUuid, String ticket) {
        if (!isVaultTicket(ticket)) {
            return false;
        }
        TicketEntry entry = tickets.get(ticket);
        if (entry == null) {
            return false;
        }
        if (entry.expiresAt().isBefore(Instant.now())) {
            tickets.remove(ticket);
            return false;
        }
        return entry.accountId() == accountId && entry.sessionUuid().equals(sessionUuid);
    }

    /**
     * 将槽位值映射中的所有 {@code vault://tk_...} 票据就地解封为新映射返回（严禁打印返回结果）。
     */
    public TicketResolutionResult resolveSlotTickets(
        long accountId,
        String sessionUuid,
        Map<String, Object> rawSlotValues,
        boolean consumeOnResolve
    ) {
        Map<String, Object> resolved = new LinkedHashMap<>();
        Map<String, String> expiredKeys = new LinkedHashMap<>();
        if (rawSlotValues != null) {
            for (Map.Entry<String, Object> entry : rawSlotValues.entrySet()) {
                Object val = entry.getValue();
                if (isVaultTicket(val)) {
                    String ticket = (String) val;
                    String plain = consumeOnResolve
                        ? consumeTicket(accountId, sessionUuid, ticket)
                        : resolveTicket(accountId, sessionUuid, ticket);
                    if (plain == null) {
                        expiredKeys.put(entry.getKey(), "敏感参数已过期或无效，请重新通过安全输入框录入");
                    } else {
                        resolved.put(entry.getKey(), plain);
                    }
                } else {
                    resolved.put(entry.getKey(), val);
                }
            }
        }
        return new TicketResolutionResult(resolved, expiredKeys);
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
        tickets.entrySet().removeIf(e ->
            e.getValue().accountId() == accountId
                && e.getValue().sessionUuid().equals(sessionUuid)
                && e.getValue().slotKey().equals(slotKey)
        );
    }

    public void clearSession(long accountId, String sessionUuid) {
        String prefix = sessionPrefix(accountId, sessionUuid);
        entries.keySet().removeIf(k -> k.startsWith(prefix));
        tickets.entrySet().removeIf(e ->
            e.getValue().accountId() == accountId
                && e.getValue().sessionUuid().equals(sessionUuid)
        );
    }

    private void evictExpired() {
        Instant now = Instant.now();
        entries.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
        tickets.entrySet().removeIf(e -> e.getValue().expiresAt().isBefore(now));
    }

    private static String sessionPrefix(long accountId, String sessionUuid) {
        return accountId + ":" + sessionUuid + ":";
    }

    private static String key(long accountId, String sessionUuid, String slotKey) {
        return sessionPrefix(accountId, sessionUuid) + slotKey;
    }

    private record EncryptedEntry(String ciphertext, Instant expiresAt) {}

    private record TicketEntry(
        long accountId,
        String sessionUuid,
        String slotKey,
        String ciphertext,
        Instant expiresAt
    ) {}

    /**
     * 票据批量解封结果。
     */
    public record TicketResolutionResult(
        Map<String, Object> resolvedValues,
        Map<String, String> expiredErrors
    ) {

        public boolean hasExpiredTickets() {
            return expiredErrors != null && !expiredErrors.isEmpty();
        }
    }
}
