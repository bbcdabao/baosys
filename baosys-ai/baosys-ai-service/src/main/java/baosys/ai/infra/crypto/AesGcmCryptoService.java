package baosys.ai.infra.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 基于 AES-256-GCM 的敏感凭据加解密与掩码服务。
 */
@Service
public class AesGcmCryptoService {

    private static final Logger LOG = LoggerFactory.getLogger(AesGcmCryptoService.class);
    private static final String VERSION_PREFIX = "v1:";
    private static final String ALGORITHM = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;
    private static final int KEY_LENGTH_BYTES = 32;
    private static final String LOCAL_DEV_SEED = "baosys-ai-local-dev-only-change-in-production";

    private final SecretKey secretKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public AesGcmCryptoService(AiCryptoProperties properties) {
        this.secretKey = resolveKey(properties.getMasterKey());
    }

    /**
     * 加密明文凭据；输入为空或空白时返回 {@code null}。
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            ByteBuffer buffer = ByteBuffer.allocate(iv.length + encrypted.length);
            buffer.put(iv);
            buffer.put(encrypted);
            return VERSION_PREFIX + Base64.getEncoder().encodeToString(buffer.array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt secret", ex);
        }
    }

    /**
     * 解密密文凭据；输入为空或空白时返回 {@code null}。
     */
    public String decrypt(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return null;
        }
        if (!ciphertext.startsWith(VERSION_PREFIX)) {
            throw new IllegalArgumentException("Unsupported ciphertext format");
        }
        try {
            byte[] payload = Base64.getDecoder().decode(ciphertext.substring(VERSION_PREFIX.length()));
            if (payload.length <= IV_LENGTH_BYTES) {
                throw new IllegalArgumentException("Corrupted ciphertext payload");
            }
            byte[] iv = new byte[IV_LENGTH_BYTES];
            byte[] encrypted = new byte[payload.length - IV_LENGTH_BYTES];
            System.arraycopy(payload, 0, iv, 0, IV_LENGTH_BYTES);
            System.arraycopy(payload, IV_LENGTH_BYTES, encrypted, 0, encrypted.length);
            Cipher cipher = Cipher.getInstance(ALGORITHM);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            byte[] decrypted = cipher.doFinal(encrypted);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to decrypt secret; check AI_CRYPTO_MASTER_KEY", ex);
        }
    }

    /**
     * 生成可安全展示的密钥掩码，例如 {@code sk-****abcd}。
     */
    public String maskSecret(String secret) {
        if (secret == null || secret.isBlank()) {
            return null;
        }
        String trimmed = secret.trim();
        int len = trimmed.length();
        if (len <= 6) {
            return "******";
        }
        if (len <= 10) {
            return trimmed.substring(0, 2) + "****" + trimmed.substring(len - 2);
        }
        return trimmed.substring(0, 4) + "****" + trimmed.substring(len - 4);
    }

    private SecretKey resolveKey(String configured) {
        if (configured == null || configured.isBlank()) {
            LOG.warn(
                "AI_CRYPTO_MASTER_KEY is not configured; using ephemeral local-dev fallback key. "
                    + "Configure a 32-byte Base64 AI_CRYPTO_MASTER_KEY in production."
            );
            try {
                byte[] derived = MessageDigest.getInstance("SHA-256")
                    .digest(LOCAL_DEV_SEED.getBytes(StandardCharsets.UTF_8));
                return new SecretKeySpec(derived, "AES");
            } catch (GeneralSecurityException ex) {
                throw new IllegalStateException("SHA-256 unavailable", ex);
            }
        }
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(configured);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("AI_CRYPTO_MASTER_KEY must be valid Base64", ex);
        }
        if (decoded.length != KEY_LENGTH_BYTES) {
            throw new IllegalStateException(
                "AI_CRYPTO_MASTER_KEY must decode to exactly 32 bytes (256-bit AES key)"
            );
        }
        return new SecretKeySpec(decoded, "AES");
    }
}
