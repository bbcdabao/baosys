package baosys.manager.app.controllers;

import baosys.common.security.token.JwtConstants;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import baosys.manager.OAuth2TestClient;
import baosys.manager.OAuth2TestClient.LoginRequest;
import baosys.manager.PostgreSqlIntegrationTest;
import baosys.manager.api.module.payloads.*;
import baosys.manager.api.module.responses.*;
import baosys.manager.app.services.*;
import baosys.manager.infra.database.mapper.*;
import com.nimbusds.jwt.SignedJWT;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserControllerIntegrationTest extends PostgreSqlIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    OAuth2TestClient auth;

    @Autowired
    BrowserAuthAppService browserAuth;

    @Autowired
    UserAppService users;

    @Autowired
    UserInfoMapper userMapper;

    @Autowired
    UserLoginMapper loginMapper;

    String adminToken() {
        return auth.login(new LoginRequest("admin", "Admin123!test", "test")).accessToken();
    }

    @Test
    void currentUserResolvesLoginSubjectToUser() throws Exception {
        var admin = userMapper.findByUserName("admin").orElseThrow();
        var result = auth.login(new LoginRequest("admin", "Admin123!test", "test"));
        // Deliberately obtain a session whose id differs from the user's id.
        if (
            SignedJWT.parse(result.accessToken())
                .getJWTClaimsSet()
                .getSubject()
                .equals(admin.getId().toString())
        ) {
            result = auth.login(new LoginRequest("admin", "Admin123!test", "test-2"));
        }
        long loginId = Long.parseLong(
            SignedJWT.parse(result.accessToken()).getJWTClaimsSet().getSubject()
        );
        assertThat(loginId).isNotEqualTo(admin.getId());
        assertThat(loginMapper.selectById(loginId).getUserInfoId()).isEqualTo(admin.getId());
        mvc.perform(get("/v1/users/me").header("Authorization", "Bearer " + result.accessToken()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.userId").value(admin.getId()))
            .andExpect(jsonPath("$.data.permissions[0]").value("MGR"))
            .andExpect(jsonPath("$.data.systemTypes").doesNotExist());
        auth.logout(result.refreshToken());
        mvc.perform(
            get("/v1/users/me").header("Authorization", "Bearer " + result.accessToken())
        ).andExpect(status().isUnauthorized());
    }

    @Test
    void createManagerAccountFilterAndDeleteThroughApi() throws Exception {
        String admin = adminToken();
        String name = "m" + UUID.randomUUID().toString().replace("-", "").substring(0, 9);
        mvc.perform(
            post("/v1/users")
                .header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"defaultSystemType":"MGR","name":"%s","pass":"secure123","permissions":["MGR","MGR:user:list"]}
                    """.formatted(name)
                )
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.permissions").value(org.hamcrest.Matchers.contains("MGR", "MGR:user:list")))
            .andExpect(jsonPath("$.data.systemTypes").doesNotExist());
        var user = userMapper.findByUserName(name).orElseThrow();
        assertThat(user.getUserPass()).isNotEqualTo("secure123");
        var login = auth.login(new LoginRequest(name, "secure123", "test"));
        var claims = SignedJWT.parse(login.accessToken()).getJWTClaimsSet();
        assertThat(claims.getClaims()).doesNotContainKey("scope");
        assertThat(claims.getStringListClaim(JwtConstants.PERMISSIONS_CLAIM)).containsExactly(
            "MGR",
            "MGR:user:list"
        );
        mvc.perform(
            get("/v1/users").header("Authorization", "Bearer " + login.accessToken())
        ).andExpect(status().isOk());
        mvc.perform(
            delete("/v1/users/" + user.getId()).header(
                "Authorization",
                "Bearer " + login.accessToken()
            )
        ).andExpect(status().isForbidden());
        mvc.perform(
            get("/v1/users")
                .param("name", name)
                .param("systemType", "MGR")
                .header("Authorization", "Bearer " + admin)
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].permissions").value(org.hamcrest.Matchers.contains("MGR", "MGR:user:list")))
            .andExpect(jsonPath("$.data.items[0].systemTypes").doesNotExist());
        mvc.perform(
            get("/v1/login-sessions")
                .param("userId", user.getId().toString())
                .header("Authorization", "Bearer " + admin)
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].permissions").value(org.hamcrest.Matchers.contains("MGR", "MGR:user:list")))
            .andExpect(jsonPath("$.data.items[0].systemTypes").doesNotExist());
        mvc.perform(
            delete("/v1/users/" + user.getId()).header("Authorization", "Bearer " + admin)
        ).andExpect(status().isOk());
        assertThat(userMapper.findById(user.getId())).isEmpty();
    }

    @Test
    void subsystemEntryWithoutApiPermissionIsInsufficient() throws Exception {
        var user = users.create(
            new UserCreateRequest("e" + UUID.randomUUID().toString().replace("-", "").substring(0, 9), "secure123", Set.of("MGR"), true, "MGR"),
            1L
        );
        var login = auth.login(new LoginRequest(user.name(), "secure123", null));
        mvc.perform(
            get("/v1/users").header("Authorization", "Bearer " + login.accessToken())
        ).andExpect(status().isForbidden());
        users.delete(user.id(), 1L);
    }

    @Test
    void rejectsOrphanPermissionAndGloballyDuplicateUsername() throws Exception {
        String admin = adminToken();
        mvc.perform(
            post("/v1/users")
                .header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"defaultSystemType\":\"MGR\",\"name\":\"orphan\",\"pass\":\"secure123\",\"permissions\":[\"MGR:user:list\"]}"
                )
        ).andExpect(status().isBadRequest());
        mvc.perform(
            post("/v1/users")
                .header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"defaultSystemType\":\"MGR\",\"name\":\"admin\",\"pass\":\"secure123\",\"permissions\":[\"MGR\"]}")
        ).andExpect(status().isConflict());
    }

    @Test
    void missingTokenIsUnauthorized() throws Exception {
        mvc.perform(get("/v1/users/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void defaultSubsystemIsRequiredAndMustExistForCreateAndUpdate() throws Exception {
        String token = adminToken();
        var user = users.create(new UserCreateRequest("d" + UUID.randomUUID().toString().replace("-", "").substring(0, 9), "secure123", Set.of("MGR"), true, "MGR"), 1L);
        try {
            for (String value : Arrays.asList(null, "", " ", "UNKNOWN")) {
                var body = new HashMap<String, Object>();
                body.put("name", "i" + UUID.randomUUID().toString().replace("-", "").substring(0, 9));
                body.put("pass", "secure123");
                body.put("permissions", List.of("MGR"));
                if (value != null) body.put("defaultSystemType", value);
                var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
                var createResult = mvc.perform(post("/v1/users").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                    .andExpect(status().isBadRequest());
                if (value == null || value.isBlank()) {
                    createResult
                        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                        .andExpect(jsonPath("$.message").value("默认子系统不能为空"));
                }
                var updateBody = new HashMap<String, Object>();
                updateBody.put("id", user.id());
                updateBody.put("pass", "secure123");
                updateBody.put("permissions", List.of("MGR"));
                if (value != null) updateBody.put("defaultSystemType", value);
                var updateResult = mvc.perform(put("/v1/users").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(updateBody)))
                    .andExpect(status().isBadRequest());
                if (value == null || value.isBlank()) {
                    updateResult
                        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                        .andExpect(jsonPath("$.message").value("默认子系统不能为空"));
                }
            }
            assertThat(userMapper.findById(user.id()).orElseThrow().getDefaultSystemType()).isEqualTo("MGR");
        } finally {
            users.delete(user.id(), 1L);
        }
    }

    @Test
    void userAndSessionSearchTreatsLikeWildcardsAsLiteralCharacters() throws Exception {
        String token = adminToken();
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 6);
        var plain = users.create(
            new UserCreateRequest("plain" + suffix, "secure123", Set.of("MGR"), true, "MGR"),
            1L
        );
        var literal = users.create(
            new UserCreateRequest("lit_a%b\\c" + suffix, "secure123", Set.of("MGR"), true, "MGR"),
            1L
        );
        try {
            // 每个账户只建立一个会话；OAuth 辅助登录会额外建立共享登录会话。
            browserAuth.login(plain.name(), "secure123", null, null);
            browserAuth.login(literal.name(), "secure123", null, null);

            for (String query : List.of("_a", "%b", "\\c", "_a%b\\c")) {
                mvc.perform(
                    get("/v1/users")
                        .param("name", query)
                        .header("Authorization", "Bearer " + token)
                )
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.items[0].name").value(literal.name()));

                mvc.perform(
                    get("/v1/login-sessions")
                        .param("userName", query.toUpperCase(Locale.ROOT))
                        .header("Authorization", "Bearer " + token)
                )
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.items[0].userName").value(literal.name()));
            }
        } finally {
            users.delete(plain.id(), 1L);
            users.delete(literal.id(), 1L);
        }
    }

    @Test
    void passwordUtf8ByteBoundariesReturnBusinessErrorOnCreateAndUpdate() throws Exception {
        String token = adminToken();
        var mapper = tools.jackson.databind.json.JsonMapper.builder().build();
        String name = "pw" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String valid72Multibyte = "密".repeat(24);
        String valid72Ascii = "a".repeat(72);

        mvc.perform(
            post("/v1/users")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    mapper.writeValueAsString(
                        Map.of(
                            "name",
                            name,
                            "pass",
                            valid72Multibyte,
                            "permissions",
                            List.of("MGR"),
                            "defaultSystemType",
                            "MGR"
                        )
                    )
                )
        ).andExpect(status().isOk());

        var created = userMapper.findByUserName(name).orElseThrow();
        try {
            browserAuth.login(name, valid72Multibyte, null, null);

            for (String invalid : List.of("a".repeat(73), "密".repeat(25), "a".repeat(71) + "é", "short77")) {
                mvc.perform(
                    post("/v1/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            mapper.writeValueAsString(
                                Map.of(
                                    "name",
                                    "x" + UUID.randomUUID().toString().replace("-", "").substring(0, 8),
                                    "pass",
                                    invalid,
                                    "permissions",
                                    List.of("MGR"),
                                    "defaultSystemType",
                                    "MGR"
                                )
                            )
                        )
                )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("USER_400_003"))
                    .andExpect(jsonPath("$.traceId").isNotEmpty());

                mvc.perform(
                    put("/v1/users")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                            mapper.writeValueAsString(
                                Map.of(
                                    "id",
                                    created.getId(),
                                    "pass",
                                    invalid,
                                    "permissions",
                                    List.of("MGR"),
                                    "defaultSystemType",
                                    "MGR"
                                )
                            )
                        )
                )
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("USER_400_003"))
                    .andExpect(jsonPath("$.traceId").isNotEmpty());
            }

            mvc.perform(
                put("/v1/users")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        mapper.writeValueAsString(
                            Map.of(
                                "id",
                                created.getId(),
                                "name",
                                "attempted-rename",
                                "pass",
                                valid72Ascii,
                                "permissions",
                                List.of("MGR"),
                                "defaultSystemType",
                                "MGR"
                            )
                        )
                    )
            )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value(name));
            assertThat(userMapper.findById(created.getId()).orElseThrow().getUserName()).isEqualTo(name);
            browserAuth.login(name, valid72Ascii, null, null);
        } finally {
            users.delete(created.getId(), 1L);
        }
    }
}
