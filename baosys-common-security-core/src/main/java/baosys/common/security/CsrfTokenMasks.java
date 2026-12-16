package baosys.common.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.util.StringUtils;

/**
 * 与 Spring Security {@code XorServerCsrfTokenRequestAttributeHandler} /
 * {@code XorCsrfTokenRequestAttributeHandler} 兼容的 BREACH XOR 掩码工具。
 *
 * <p>格式为 Base64URL 编码的 {@code [randomBytes || (randomBytes XOR tokenBytes)]}，
 * 使 Manager（Servlet）签发的掩码令牌可被各网关（WebFlux）直接原生校验。</p>
 */
public final class CsrfTokenMasks {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_COOKIE_LENGTH = 128;

    private CsrfTokenMasks() {}

    /**
     * 为原始 CSRF 令牌生成一次性的 BREACH XOR 掩码字符串。
     *
     * @param rawToken 原始 CSRF 令牌（存入 HttpOnly Cookie 的值）
     * @return Base64URL 编码的掩码令牌，供前端放入请求头
     */
    public static String mask(String rawToken) {
        if (!StringUtils.hasText(rawToken)) {
            throw new IllegalArgumentException("rawToken must not be blank");
        }
        byte[] tokenBytes = rawToken.getBytes(StandardCharsets.UTF_8);
        byte[] randomBytes = new byte[tokenBytes.length];
        RANDOM.nextBytes(randomBytes);
        byte[] combined = new byte[tokenBytes.length * 2];
        System.arraycopy(randomBytes, 0, combined, 0, randomBytes.length);
        for (int i = 0; i < tokenBytes.length; i++) {
            combined[randomBytes.length + i] = (byte) (randomBytes[i] ^ tokenBytes[i]);
        }
        return Base64.getUrlEncoder().encodeToString(combined);
    }

    /**
     * 校验已存在的 CSRF Cookie 值是否安全可复用（非空白、长度合理且仅含安全字符）。
     *
     * @param value Cookie 值
     * @return 是否可复用
     */
    public static boolean isValidCookieValue(String value) {
        if (!StringUtils.hasText(value) || value.length() > MAX_COOKIE_LENGTH) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            boolean allowed =
                (ch >= 'a' && ch <= 'z') ||
                (ch >= 'A' && ch <= 'Z') ||
                (ch >= '0' && ch <= '9') ||
                ch == '-' ||
                ch == '_';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }
}
