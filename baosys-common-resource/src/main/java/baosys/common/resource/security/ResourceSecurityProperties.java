package baosys.common.resource.security;

import baosys.common.security.AbstractEndpointAccessProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 资源服务入口安全策略配置，绑定 {@code baosys.security.resource} 下的项目扩展属性。
 *
 * <p>路径使用服务内部路径，不包含 Servlet context-path，例如 {@code /v1/users/me}。
 * 公开路径之外的请求必须通过 JWT 认证；具体 API 权限由 {@code @PreAuthorize} 等方法级规则声明，
 * 未声明额外规则的接口仅要求认证。接口内部仍需执行数据归属和业务权限校验。
 * 标准 OAuth2 参数由 Spring Boot 自身绑定，不由本类管理。</p>
 */
@ConfigurationProperties("baosys.security.resource")
public class ResourceSecurityProperties extends AbstractEndpointAccessProperties {}
