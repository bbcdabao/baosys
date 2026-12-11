package baosys.common.gateway.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * 网关安全组合配置。
 *
 * <p>由 {@link EnableGatewaySecurity} 引入，负责装配 JWT 解码器、网关安全过滤链、
 * Spring CSRF 防护、可选浏览器 OAuth2 会话配置，以及已认证 JWT 的 Bearer 转发过滤器。
 * 网关服务只需要启用该注解并配置公钥/JWKS，就能获得统一的入口安全能力。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@EnableConfigurationProperties(GatewaySecurityProperties.class)
@Import({
    ReactiveJwtDecoderConfiguration.class,
    GatewaySecurityFilterChainConfiguration.class,
    CsrfController.class,
    BrowserOAuth2Configuration.class
})
public class GatewaySecurityConfiguration {

    /**
     * 将 Spring 已认证 JWT 转发为下游服务可识别的 Bearer 请求头。
     *
     * <p>该过滤器只在 Spring Cloud Gateway 环境存在时注册，避免普通 Servlet 资源服务
     * 引入无意义的 WebFlux 过滤器 Bean。</p>
     */
    @Bean
    @ConditionalOnClass(GlobalFilter.class)
    @ConditionalOnMissingBean
    JwtTokenRelayFilter jwtTokenRelayFilter(GatewaySecurityProperties properties) {
        return new JwtTokenRelayFilter(properties);
    }
}
