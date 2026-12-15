package baosys.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import baosys.common.security.token.JwtConstants;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AiIntegrationTest.TestTokens.class)
class AiIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");
    static HttpServer stubModelServer;
    static String stubModelBaseUrl;

    static {
        POSTGRES.start();
    }

    @BeforeAll
    static void startStubServer() throws Exception {
        stubModelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stubModelServer.createContext("/compatible-mode/v1/chat/completions", exchange -> {
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"OK from Qwen stub\"}}]}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stubModelServer.start();
        stubModelBaseUrl = "http://127.0.0.1:" + stubModelServer.getAddress().getPort()
            + "/compatible-mode/v1";
    }

    @AfterAll
    static void stopStubServer() {
        if (stubModelServer != null) {
            stubModelServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_USERNAME", POSTGRES::getUsername);
        registry.add("DB_PASSWORD", POSTGRES::getPassword);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void enforcesSchemaIsolationPermissionsModelCrudAndTargetServiceCrud() throws Exception {
        // 独立 ai schema 具备全部核心表，不包含任何 Manager 表。
        assertThat(
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='ai'",
                String.class
            )
        )
            .contains(
                "ai_model_provider",
                "ai_target_service",
                "ai_api_template",
                "ai_api_template_slot",
                "ai_conversation",
                "ai_message",
                "ai_invocation_audit"
            )
            .doesNotContain("user_info", "user_login");

        // 权限拒绝 403 与无 account_id 返回 401。
        mvc.perform(get("/v1/models").header("Authorization", "Bearer legacy-no-account"))
            .andExpect(status().isUnauthorized());

        mvc.perform(
            post("/v1/models")
                .header("Authorization", "Bearer read-only-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "providerCode", "blocked",
                    "name", "Blocked",
                    "modelType", "LLM",
                    "protocol", "OPENAI_COMPATIBLE",
                    "baseUrl", stubModelBaseUrl,
                    "modelName", "qwen-plus"
                )))
        ).andExpect(status().isForbidden());

        // 1. 新增阿里云通义千问模型并校验加密存储与掩码响应。
        String createBody = mvc.perform(
            post("/v1/models")
                .header("Authorization", "Bearer admin-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "providerCode", "qwen-plus-prod",
                    "name", "通义千问 Plus",
                    "modelType", "LLM",
                    "protocol", "OPENAI_COMPATIBLE",
                    "baseUrl", stubModelBaseUrl + "/",
                    "modelName", "qwen-plus",
                    "apiKey", "sk-dashscope-99887766",
                    "isDefault", true
                )))
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.baseUrl").value(stubModelBaseUrl))
            .andExpect(jsonPath("$.data.hasApiKey").value(true))
            .andExpect(jsonPath("$.data.apiKeyMask").value("sk-d****7766"))
            .andExpect(jsonPath("$.data.isDefault").value(true))
            .andExpect(jsonPath("$.data.createdBy").value(101))
            .andReturn()
            .getResponse()
            .getContentAsString();

        long firstModelId = mapper.readTree(createBody).path("data").path("id").asLong();
        String storedCiphertext = jdbc.queryForObject(
            "SELECT api_key_ciphertext FROM ai_model_provider WHERE id = ?",
            String.class,
            firstModelId
        );
        assertThat(storedCiphertext).startsWith("v1:").doesNotContain("sk-dashscope");

        // 2. 重复编码返回 AI_409_001 与透传的 traceId。
        mvc.perform(
            post("/v1/models")
                .header("Authorization", "Bearer admin-101")
                .header("X-Trace-Id", "ai-dup-model-trace")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "providerCode", "qwen-plus-prod",
                    "name", "重复模型",
                    "modelType", "LLM",
                    "protocol", "OPENAI_COMPATIBLE",
                    "baseUrl", stubModelBaseUrl,
                    "modelName", "qwen-plus"
                )))
        )
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("AI_409_001"))
            .andExpect(jsonPath("$.traceId").value("ai-dup-model-trace"));

        // 3. 更新模型留空 apiKey 时保留原加密密钥。
        mvc.perform(
            put("/v1/models/" + firstModelId)
                .header("Authorization", "Bearer admin-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "name", "通义千问 Max",
                    "protocol", "OPENAI_COMPATIBLE",
                    "baseUrl", stubModelBaseUrl,
                    "modelName", "qwen-max",
                    "apiKey", ""
                )))
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.name").value("通义千问 Max"))
            .andExpect(jsonPath("$.data.modelName").value("qwen-max"))
            .andExpect(jsonPath("$.data.hasApiKey").value(true))
            .andExpect(jsonPath("$.data.apiKeyMask").value("sk-d****7766"));

        // 4. 实时连通性测试命中桩服务成功。
        mvc.perform(
            post("/v1/models/" + firstModelId + "/test")
                .header("Authorization", "Bearer admin-101")
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.success").value(true))
            .andExpect(jsonPath("$.data.replyPreview").value("OK from Qwen stub"));

        // 5. 新增第二个模型并切换默认，校验同类型仅保留一个默认。
        String secondBody = mvc.perform(
            post("/v1/models")
                .header("Authorization", "Bearer admin-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "providerCode", "qwen-turbo",
                    "name", "通义千问 Turbo",
                    "modelType", "LLM",
                    "protocol", "OPENAI_COMPATIBLE",
                    "baseUrl", stubModelBaseUrl,
                    "modelName", "qwen-turbo",
                    "isDefault", false
                )))
        )
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
        long secondModelId = mapper.readTree(secondBody).path("data").path("id").asLong();

        mvc.perform(
            put("/v1/models/" + secondModelId + "/default")
                .header("Authorization", "Bearer admin-101")
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.isDefault").value(true));

        mvc.perform(get("/v1/models/" + firstModelId).header("Authorization", "Bearer read-only-101"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.isDefault").value(false));

        // 6. 目标服务白名单 CRUD 与 URL 安全校验。
        mvc.perform(
            post("/v1/target-services")
                .header("Authorization", "Bearer admin-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "serviceCode", "BAD_SVC",
                    "name", "非法协议",
                    "systemCode", "MGR",
                    "baseUrl", "file:///etc/passwd"
                )))
        )
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("AI_400_002"));

        String svcResp = mvc.perform(
            post("/v1/target-services")
                .header("Authorization", "Bearer admin-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of(
                    "serviceCode", "MGR_GATEWAY",
                    "name", "BaoSys Manager 网关",
                    "systemCode", "MGR",
                    "baseUrl", "http://127.0.0.1:8080/"
                )))
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.baseUrl").value("http://127.0.0.1:8080"))
            .andExpect(jsonPath("$.data.defaultAuthMode").value("USER_JWT_PASSTHROUGH"))
            .andReturn()
            .getResponse()
            .getContentAsString();

        JsonNode svcNode = mapper.readTree(svcResp).path("data");
        long svcId = svcNode.path("id").asLong();

        mvc.perform(
            get("/v1/target-services")
                .param("systemCode", "MGR")
                .header("Authorization", "Bearer read-only-101")
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].serviceCode").value("MGR_GATEWAY"));

        mvc.perform(delete("/v1/target-services/" + svcId).header("Authorization", "Bearer admin-101"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestTokens {

        @Bean
        @Primary
        JwtDecoder testJwtDecoder() {
            return token -> switch (token) {
                case "read-only-101" -> jwt(
                    token,
                    "5001",
                    "101",
                    List.of("AI", "AI:model:list", "AI:service:list")
                );
                case "admin-101" -> jwt(
                    token,
                    "5001",
                    "101",
                    List.of("AI", "AI:model:list", "AI:model:manage", "AI:service:list", "AI:service:manage")
                );
                case "legacy-no-account" -> jwt(
                    token,
                    "5001",
                    null,
                    List.of("AI", "AI:model:list")
                );
                default -> throw new BadJwtException("Unknown test token");
            };
        }

        private static Jwt jwt(String token, String sub, String accountId, List<String> permissions) {
            var builder = Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .header("typ", "at+jwt")
                .header("kid", "test")
                .subject(sub)
                .issuer("http://localhost:9090/baosys-manager")
                .audience(List.of(JwtConstants.ACCESS_TOKEN_AUDIENCE))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(300))
                .claim("jti", "jti-" + token)
                .claim("client_id", JwtConstants.BROWSER_CLIENT_ID)
                .claim(JwtConstants.PERMISSIONS_CLAIM, permissions);
            if (accountId != null) {
                builder.claim(JwtConstants.ACCOUNT_ID_CLAIM, accountId);
            }
            return builder.build();
        }
    }
}
