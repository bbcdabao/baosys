package baosys.notes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import baosys.common.security.jwt.JwtConstants;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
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

@SpringBootTest
@AutoConfigureMockMvc
@Import(NotesIntegrationTest.TestTokens.class)
class NotesIntegrationTest {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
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

    @Test
    void enforcesPermissionsStableAccountOwnershipAndBusinessErrorContract() throws Exception {
        // 独立 notes schema，不创建或读取任何 Manager 表。
        assertThat(
            jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema='notes'",
                String.class
            )
        )
            .contains("demo_note")
            .doesNotContain("user_info", "user_login");

        // 缺少 DEMO:note:create 时 403；仅凭旧令牌（无 account_id）返回 401。
        mvc.perform(
            post("/v1/notes")
                .header("Authorization", "Bearer list-only-account-101")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Blocked\",\"content\":\"no create\"}")
        ).andExpect(status().isForbidden());

        mvc.perform(get("/v1/notes").header("Authorization", "Bearer legacy-no-account-id"))
            .andExpect(status().isUnauthorized());

        // 账号 101 用登录记录 sub=5001 创建便笺。
        mvc.perform(
            post("/v1/notes")
                .header("Authorization", "Bearer full-101-sub-5001")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"First Note\",\"content\":\"Owned by 101\"}")
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.code").value("SUCCESS"))
            .andExpect(jsonPath("$.data.ownerAccountId").value(101))
            .andExpect(jsonPath("$.data.title").value("First Note"));

        // 重复标题返回业务错误码 NOTE_409_001 与非空 traceId。
        mvc.perform(
            post("/v1/notes")
                .header("Authorization", "Bearer full-101-sub-5001")
                .header("X-Trace-Id", "notes-dup-trace")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"First Note\",\"content\":\"duplicate\"}")
        )
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("NOTE_409_001"))
            .andExpect(jsonPath("$.traceId").value("notes-dup-trace"));

        // 账号 101 重登后 sub 变为 9002，但 account_id 仍为 101，能读取原有便笺。
        mvc.perform(get("/v1/notes").header("Authorization", "Bearer full-101-sub-9002"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].ownerAccountId").value(101))
            .andExpect(jsonPath("$.data[0].title").value("First Note"));

        // 账号 202 隔离，看不到账号 101 的数据。
        mvc.perform(get("/v1/notes").header("Authorization", "Bearer full-202-sub-7001"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(0));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestTokens {

        @Bean
        @Primary
        JwtDecoder testJwtDecoder() {
            return token -> switch (token) {
                case "list-only-account-101" -> jwt(token, "5001", "101", List.of("DEMO", "DEMO:note:list"));
                case "full-101-sub-5001" -> jwt(token, "5001", "101", List.of("DEMO", "DEMO:note:list", "DEMO:note:create"));
                case "full-101-sub-9002" -> jwt(token, "9002", "101", List.of("DEMO", "DEMO:note:list", "DEMO:note:create"));
                case "full-202-sub-7001" -> jwt(token, "7001", "202", List.of("DEMO", "DEMO:note:list", "DEMO:note:create"));
                case "legacy-no-account-id" -> jwt(token, "5001", null, List.of("DEMO", "DEMO:note:list"));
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
