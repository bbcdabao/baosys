package baosys.common.resource.security;

import baosys.common.security.token.JwtAuthenticationConverters;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/**
 * 资源服务安全组合配置。
 *
 * <p>由 {@link EnableResourceSecurity} 引入，开启方法级鉴权，装配 JWT 解码器、
 * 资源服务安全过滤链与权限转换器，用于完成“已登录用户是否有权调用当前接口”的校验。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableMethodSecurity
@EnableConfigurationProperties(ResourceSecurityProperties.class)
@Import({
    JwtDecoderConfiguration.class,
    ResourceServerSecurityConfiguration.class
})
public class ResourceSecurityConfiguration {

    /**
     * 创建 JWT 权限转换器，供资源服务器过滤链使用。
     *
     * <p>转换器只负责从 token 中提取权限；具体权限表达式仍由业务接口上的
     * {@code @PreAuthorize} 声明。</p>
     */
    @Bean
    @ConditionalOnMissingBean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        return JwtAuthenticationConverters.create();
    }
}
