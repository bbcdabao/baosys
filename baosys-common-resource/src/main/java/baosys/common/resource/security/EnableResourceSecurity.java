package baosys.common.resource.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;

/**
 * 开启资源服务安全保护。
 *
 * <p>用于认证中心或受保护的 Servlet 业务微服务。开启后服务按 OAuth2 资源服务器方式校验 JWT，
 * 将令牌中的 {@code permissions} 声明映射为无前缀 Spring Security 权限，并启用方法级鉴权
 * （如 {@code @PreAuthorize("hasAuthority('MGR:user:list')")}）。</p>
 *
 * <p>适合标注在 Servlet 业务服务启动类上。启用后需配置本地公钥或
 * {@code spring.security.oauth2.resourceserver.jwt.jwk-set-uri}、可信 issuer 及必要的公开路径白名单。</p>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(ResourceSecurityImportSelector.class)
public @interface EnableResourceSecurity {}
