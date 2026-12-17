package baosys.ai.app.controllers;

import baosys.common.resource.security.JwtAccountId;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * 从已验签的 Spring Security 上下文提取稳定账户 ID、原始 Bearer 令牌与权限集合。
 */
public final class CurrentAccount {

    private CurrentAccount() {}

    public static long requireAccountId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken() != null) {
            return JwtAccountId.require(jwtAuth.getToken());
        }
        throw new InvalidBearerTokenException("Missing verified JWT principal");
    }

    /**
     * 提取当前已验签请求携带的原始 Bearer JWT 字符串，供模板调用下游子系统时透明传递身份。
     */
    public static String requireBearerToken() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth
            && jwtAuth.getToken() != null
            && jwtAuth.getToken().getTokenValue() != null
            && !jwtAuth.getToken().getTokenValue().isBlank()) {
            return jwtAuth.getToken().getTokenValue();
        }
        throw new InvalidBearerTokenException("Missing verified JWT bearer token");
    }

    /**
     * 提取当前登录用户已验签的全部权限码集合，用于 AI 匹配接口模板前的权限前置过滤。
     */
    public static Set<String> currentPermissions() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return Set.of();
        }
        return auth.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .collect(Collectors.toUnmodifiableSet());
    }
}
