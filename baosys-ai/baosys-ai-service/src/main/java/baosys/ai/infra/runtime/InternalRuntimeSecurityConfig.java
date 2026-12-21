package baosys.ai.infra.runtime;

import baosys.common.api.ApiResponse;
import baosys.common.resource.security.ResourceServerSecurityConfiguration;
import baosys.common.web.TraceIds;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * 面向 Python LangGraph 执行面（{@code baosys-ai-runtime}）的内部受控回调安全过滤链。
 *
 * <p>仅匹配 {@code /internal/**}，优先于默认 OAuth2 资源服务过滤链执行；
 * 强制校验共享内网密钥 {@code X-Internal-Token}（常量时间比对），绝不依赖公网 Cookie。</p>
 */
@Configuration(proxyBeanMethods = false)
public class InternalRuntimeSecurityConfig {

    @Bean
    @Order(ResourceServerSecurityConfiguration.DEFAULT_FILTER_CHAIN_ORDER - 50)
    SecurityFilterChain internalRuntimeSecurityFilterChain(
        HttpSecurity http,
        AiRuntimeProperties runtimeProperties,
        ObjectMapper objectMapper
    ) throws Exception {
        InternalTokenAuthenticationFilter tokenFilter = new InternalTokenAuthenticationFilter(
            runtimeProperties,
            objectMapper
        );
        return http
            .securityMatcher("/internal/**")
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority("ROLE_AI_INTERNAL"))
            .addFilterBefore(tokenFilter, UsernamePasswordAuthenticationFilter.class)
            .build();
    }

    /**
     * 内网零信任共享密钥鉴权过滤器。
     */
    static final class InternalTokenAuthenticationFilter extends OncePerRequestFilter {

        private final AiRuntimeProperties properties;
        private final ObjectMapper objectMapper;

        InternalTokenAuthenticationFilter(AiRuntimeProperties properties, ObjectMapper objectMapper) {
            this.properties = properties;
            this.objectMapper = objectMapper;
        }

        @Override
        protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
        ) throws ServletException, IOException {
            String expected = properties.getInternalToken() == null
                ? ""
                : properties.getInternalToken().trim();
            if (expected.isEmpty()) {
                writeJsonError(
                    response,
                    HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "AI_503_012",
                    "内部回调令牌 AI_RUNTIME_INTERNAL_TOKEN 未配置，拒绝访问"
                );
                return;
            }

            String provided = request.getHeader(AiRuntimeClient.HEADER_INTERNAL_TOKEN);
            if (provided == null || !constantTimeEquals(provided.trim(), expected)) {
                writeJsonError(
                    response,
                    HttpServletResponse.SC_UNAUTHORIZED,
                    "AI_401_010",
                    "无效或缺失 X-Internal-Token"
                );
                return;
            }

            UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                "baosys-ai-runtime",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_AI_INTERNAL"))
            );
            SecurityContextHolder.getContext().setAuthentication(auth);
            filterChain.doFilter(request, response);
        }

        private static boolean constantTimeEquals(String a, String b) {
            return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
            );
        }

        private void writeJsonError(
            HttpServletResponse response,
            int httpStatus,
            String code,
            String message
        ) throws IOException {
            response.setStatus(httpStatus);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            ApiResponse<Void> body = ApiResponse.failure(code, message, TraceIds.current());
            response.getWriter().write(objectMapper.writeValueAsString(body));
        }
    }
}
