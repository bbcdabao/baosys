package baosys.manager.app.controllers;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import baosys.common.resource.security.JwtAccountId;
import baosys.common.security.token.JwtConstants;
import baosys.example.AccountOwnedRecordController;
import baosys.manager.OAuth2TestClient;
import baosys.manager.PostgreSqlIntegrationTest;
import baosys.manager.api.module.payloads.UserCreateRequest;
import baosys.manager.api.module.responses.UserResponse;
import baosys.manager.app.services.BrowserAuthAppService;
import baosys.manager.app.services.UserAppService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@ActiveProfiles("test")
@Import(AccountOwnedRecordController.class)
class AccountIdentityIntegrationTest extends PostgreSqlIntegrationTest {
    private static final String RECORDS = "/identity-example/records";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired BrowserAuthAppService auth;
    @Autowired UserAppService users;
    @Autowired OAuth2TestClient oauth;
    @Autowired OAuth2AuthorizationService authorizations;
    @Autowired JwtDecoder decoder;
    @Autowired JwtEncoder encoder;
    private final List<UserResponse> accounts = new ArrayList<>();

    @BeforeEach
    void createBusinessTable() {
        jdbc.execute("""
            CREATE TABLE identity_example_record (
                id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                owner_id BIGINT NOT NULL,
                body TEXT NOT NULL
            )
            """);
    }

    @AfterEach
    void cleanup() {
        jdbc.execute("DROP TABLE IF EXISTS identity_example_record");
        accounts.forEach(user -> users.delete(user.id(), 9001L));
    }

    @Test
    void ownershipSurvivesDevicesReloginRefreshAndOAuthButDoesNotFollowAnAccountSwitch() throws Exception {
        var alice = createAccount();
        var bob = createAccount();
        var first = auth.login(alice.name(), "secure123", null, null);
        createRecord(first.accessToken(), "alice", bob.id());
        var device = auth.login(alice.name(), "secure123", null, null);
        var refreshed = auth.refresh(first.refreshToken());
        assertThat(decoder.decode(refreshed.accessToken()).getSubject())
            .isEqualTo(decoder.decode(first.accessToken()).getSubject());
        assertRecords(refreshed.accessToken(), alice.id(), "alice");
        var relogin = auth.login(alice.name(), "secure123", refreshed.refreshToken(), null);
        var external = oauth.loginWithPkce(new OAuth2TestClient.LoginRequest(alice.name(), "secure123", "test"));
        var externalRefresh = oauth.refresh(external.refreshToken());

        assertThat(List.of(first.accessToken(), device.accessToken(), relogin.accessToken(), external.accessToken())
            .stream().map(token -> decoder.decode(token).getSubject()).toList()).doesNotHaveDuplicates();
        for (String token : List.of(device.accessToken(), relogin.accessToken(), external.accessToken(), externalRefresh.accessToken())) {
            assertRecords(token, alice.id(), "alice");
        }
        mvc.perform(get("/v1/users/me").header("Authorization", "Bearer " + first.accessToken()))
            .andExpect(status().isUnauthorized());

        var switched = auth.login(bob.name(), "secure123", relogin.refreshToken(), null);
        assertRecords(switched.accessToken(), bob.id());
        createRecord(switched.accessToken(), "bob", alice.id());
        assertRecords(switched.accessToken(), bob.id(), "bob");
        assertRecords(device.accessToken(), alice.id(), "alice");
        mvc.perform(get("/v1/users/me").header("Authorization", "Bearer " + relogin.accessToken()))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void legacySharedLoginRemainsUsableAndRefreshUnlocksAccountAwareBusiness() throws Exception {
        var user = createAccount();
        var login = auth.login(user.name(), "secure123", null, null);
        createRecord(login.accessToken(), "existing", 999L);
        assertLegacyBoundary(storeLegacyAccess(login.refreshToken()), user.id());
        assertRecords(auth.refresh(login.refreshToken()).accessToken(), user.id(), "existing");
    }

    @Test
    void legacyOAuthTokenAndStoredClaimsUpgradeOnRefresh() throws Exception {
        var user = createAccount();
        var login = oauth.loginWithPkce(new OAuth2TestClient.LoginRequest(user.name(), "secure123", "test"));
        createRecord(login.accessToken(), "existing", 999L);
        assertLegacyBoundary(storeLegacyAccess(login.refreshToken()), user.id());
        assertRecords(oauth.refresh(login.refreshToken()).accessToken(), user.id(), "existing");
    }

    @Test
    void malformedAccountClaimsProduceAnAuthenticationChallengeAtTheBusinessBoundary() throws Exception {
        var user = createAccount();
        var jwt = decoder.decode(auth.login(user.name(), "secure123", null, null).accessToken());
        for (Object value : List.of(42, "0", "01", "9223372036854775808")) {
            var claims = JwtClaimsSet.builder().claims(map -> map.putAll(jwt.getClaims()))
                .claim(JwtConstants.ACCOUNT_ID_CLAIM, value).build();
            assertAccountRequired(sign(claims).getTokenValue());
        }
    }

    private UserResponse createAccount() {
        var user = users.create(new UserCreateRequest("id" + UUID.randomUUID().toString().substring(0, 8),
            "secure123", Set.of("MGR", "MGR:user:list"), true, "MGR"), 9001L);
        accounts.add(user);
        return user;
    }

    private void createRecord(String token, String body, long suppliedOwner) throws Exception {
        // 请求中的账户 ID 不作为归属依据；只有已验签声明决定 owner_id。
        mvc.perform(post(RECORDS).header("Authorization", "Bearer " + token)
            .queryParam("account_id", Long.toString(suppliedOwner)).contentType(MediaType.APPLICATION_JSON)
            .content(tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(Map.of("body", body))))
            .andExpect(status().isOk());
    }

    private void assertRecords(String token, long accountId, String... bodies) throws Exception {
        var jwt = decoder.decode(token);
        assertThat(jwt.getClaims()).containsEntry(JwtConstants.ACCOUNT_ID_CLAIM, Long.toString(accountId));
        assertThat(JwtAccountId.require(jwt)).isEqualTo(accountId);
        mvc.perform(get(RECORDS).header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data").value(org.hamcrest.Matchers.equalTo(List.of(bodies))));
    }

    private void assertLegacyBoundary(String token, long accountId) throws Exception {
        assertThat(decoder.decode(token).getClaims()).doesNotContainKey(JwtConstants.ACCOUNT_ID_CLAIM);
        mvc.perform(get("/v1/users/me").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value(accountId));
        assertAccountRequired(token);
    }

    private void assertAccountRequired(String token) throws Exception {
        mvc.perform(get(RECORDS).header("Authorization", "Bearer " + token))
            .andExpect(status().isUnauthorized())
            .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.containsString("invalid_token")))
            .andExpect(header().string("WWW-Authenticate", org.hamcrest.Matchers.containsString("refresh")))
            .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    private String storeLegacyAccess(String refreshToken) {
        var authorization = authorizations.findByToken(refreshToken, OAuth2TokenType.REFRESH_TOKEN);
        var stored = authorization.getAccessToken();
        var legacy = sign(JwtClaimsSet.builder().claims(claims -> {
            claims.putAll(stored.getClaims());
            claims.remove(JwtConstants.ACCOUNT_ID_CLAIM);
        }).build());
        authorizations.save(OAuth2Authorization.from(authorization).token(
            new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, legacy.getTokenValue(),
                legacy.getIssuedAt(), legacy.getExpiresAt(), stored.getToken().getScopes()),
            metadata -> metadata.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, legacy.getClaims())
        ).build());
        assertThat(authorizations.findById(authorization.getId()).getAccessToken().getClaims())
            .doesNotContainKey(JwtConstants.ACCOUNT_ID_CLAIM);
        return legacy.getTokenValue();
    }

    private Jwt sign(JwtClaimsSet claims) {
        return encoder.encode(JwtEncoderParameters.from(
            JwsHeader.with(SignatureAlgorithm.RS256).type("at+jwt").build(), claims));
    }
}
