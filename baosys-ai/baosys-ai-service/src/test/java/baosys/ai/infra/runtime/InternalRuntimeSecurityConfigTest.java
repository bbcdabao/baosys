package baosys.ai.infra.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.json.JsonMapper;

class InternalRuntimeSecurityConfigTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsWhenTokenUnconfiguredOrMismatchedAndAllowsValidToken() throws Exception {
        AiRuntimeProperties props = new AiRuntimeProperties();
        JsonMapper mapper = JsonMapper.builder().build();
        var filter = new InternalRuntimeSecurityConfig.InternalTokenAuthenticationFilter(props, mapper);

        // 1. 未配置内部令牌时拒绝访问（503）
        MockHttpServletRequest req1 = new MockHttpServletRequest("POST", "/internal/v1/executor/http");
        MockHttpServletResponse resp1 = new MockHttpServletResponse();
        AtomicBoolean passed = new AtomicBoolean(false);
        FilterChain chain = (req, res) -> passed.set(true);

        filter.doFilter(req1, resp1, chain);
        assertThat(resp1.getStatus()).isEqualTo(503);
        assertThat(passed.get()).isFalse();

        // 2. 配置令牌后，错令牌返回 401
        props.setInternalToken("top-secret-internal-token");
        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/internal/v1/executor/http");
        req2.addHeader(AiRuntimeClient.HEADER_INTERNAL_TOKEN, "wrong-token");
        MockHttpServletResponse resp2 = new MockHttpServletResponse();
        filter.doFilter(req2, resp2, chain);
        assertThat(resp2.getStatus()).isEqualTo(401);
        assertThat(passed.get()).isFalse();

        // 3. 正确令牌放行并写入 ROLE_AI_INTERNAL 认证上下文
        MockHttpServletRequest req3 = new MockHttpServletRequest("POST", "/internal/v1/executor/http");
        req3.addHeader(AiRuntimeClient.HEADER_INTERNAL_TOKEN, "top-secret-internal-token");
        MockHttpServletResponse resp3 = new MockHttpServletResponse();
        filter.doFilter(req3, resp3, chain);
        assertThat(resp3.getStatus()).isEqualTo(200);
        assertThat(passed.get()).isTrue();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
            .extracting("authority")
            .containsExactly("ROLE_AI_INTERNAL");
    }
}
