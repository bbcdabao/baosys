package baosys.manager.infra.security;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.util.StringUtils;

/**
 * 浏览器共享登录配置：维护可信前端来源与刷新令牌 Cookie 作用域路径。
 *
 * @param managerOrigin 浏览器可访问的公开来源地址，用于校验共享登录的返回地址
 * @param refreshCookiePath 刷新令牌 Cookie 的 Path，默认仅发送给共享登录接口
 */
@ConfigurationProperties("baosys.shared-login")
public record SharedLoginProperties(
    String managerOrigin,
    String refreshCookiePath
) {
    /**
     * 刷新令牌默认作用域路径，缩小浏览器携带范围。
     */
    public static final String DEFAULT_REFRESH_COOKIE_PATH = "/api/baosys-manager/v1/browser-auth";

    @ConstructorBinding
    public SharedLoginProperties {
        managerOrigin = managerOrigin == null ? "http://localhost:8080" : managerOrigin;
        origin(managerOrigin);
        refreshCookiePath = refreshCookiePath == null
            ? DEFAULT_REFRESH_COOKIE_PATH
            : validateCookiePath(refreshCookiePath);
    }

    public SharedLoginProperties(String managerOrigin) {
        this(managerOrigin, DEFAULT_REFRESH_COOKIE_PATH);
    }

    /**
     * 配置项必须是纯来源地址，不接受路径、用户信息、查询参数或片段。
     */
    private static URI origin(String value) {
        URI uri = URI.create(value);
        if (
            !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) ||
            uri.getHost() == null ||
            uri.getUserInfo() != null ||
            uri.getRawQuery() != null ||
            uri.getRawFragment() != null ||
            (uri.getRawPath() != null && !uri.getRawPath().isEmpty())
        ) {
            throw new IllegalArgumentException("Expected an HTTP(S) origin without path: " + value);
        }
        return uri;
    }

    private static String validateCookiePath(String value) {
        if (!StringUtils.hasText(value) || !value.startsWith("/") || value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("Expected a cookie path starting with '/': " + value);
        }
        return value;
    }
}
