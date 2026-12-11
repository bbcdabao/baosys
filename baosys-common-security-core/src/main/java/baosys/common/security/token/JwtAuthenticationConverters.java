package baosys.common.security.token;

import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/**
 * JWT 认证转换器工厂。
 *
 * <p>创建将 JWT 载荷转换为 Spring Security {@code Authentication} 的标准转换器，
 * 把 {@code permissions} 中的系统入口（如 {@code MGR}）和接口权限（如 {@code MGR:user:list}）
 * 原样映射为无前缀 authority。</p>
 */
public final class JwtAuthenticationConverters {

    private JwtAuthenticationConverters() {}

    /**
     * 创建平台统一的 JWT 权限认证转换器。
     */
    public static JwtAuthenticationConverter create() {
        var permissions = new JwtGrantedAuthoritiesConverter();
        permissions.setAuthoritiesClaimName(JwtConstants.PERMISSIONS_CLAIM);
        permissions.setAuthorityPrefix("");
        var converter = new JwtAuthenticationConverter();
        // 系统入口与接口权限均以 permissions 为唯一来源。
        converter.setJwtGrantedAuthoritiesConverter(permissions);
        return converter;
    }
}
