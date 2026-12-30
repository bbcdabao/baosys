package baosys.ai.infra.template;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TargetApiExecutorTest {

    private HttpServer server;
    private String baseUrl;
    private List<InvocationAuditEntity> recordedAudits;
    private AtomicReference<String> receivedAuthHeader;
    private AtomicReference<String> receivedApiKeyHeader;
    private TargetApiExecutor executor;

    @BeforeEach
    void setUp() throws IOException {
        recordedAudits = new ArrayList<>();
        receivedAuthHeader = new AtomicReference<>();
        receivedApiKeyHeader = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/baosys-manager/v1/users", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            receivedAuthHeader.set(auth);
            if (!"Bearer valid-user-jwt".equals(auth)) {
                byte[] denied = "{\"code\":\"FORBIDDEN\",\"message\":\"权限不足\"}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(403, denied.length);
                exchange.getResponseBody().write(denied);
                exchange.close();
                return;
            }
            byte[] ok = "{\"code\":\"SUCCESS\",\"data\":{\"total\":1,\"items\":[{\"name\":\"admin\"}]}}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/external/orders", exchange -> {
            receivedAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedApiKeyHeader.set(exchange.getRequestHeaders().getFirst("X-Api-Key"));
            byte[] body = "{\"code\":0,\"msg\":\"ok\",\"data\":{\"orderNo\":\"ORD-100\"}}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/external/string-code", exchange -> {
            byte[] body = "{\"code\":\"200\",\"message\":\"done\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        InvocationAuditRepository fakeRepo = new InvocationAuditRepository(null) {
            @Override
            public InvocationAuditEntity insert(InvocationAuditEntity entity) {
                InvocationAuditEntity saved = new InvocationAuditEntity(
                    recordedAudits.size() + 1L,
                    entity.traceId(), entity.accountId(), entity.conversationId(), entity.templateId(),
                    entity.templateCode(), entity.targetSystemCode(), entity.httpMethod(),
                    entity.resolvedUrl(), entity.maskedRequestJson(), entity.httpStatus(),
                    entity.success(), entity.errorCode(), entity.errorMessage(), entity.latencyMs(),
                    entity.llmModelUsed(), entity.promptTokens(), entity.completionTokens(),
                    OffsetDateTime.now()
                );
                recordedAudits.add(saved);
                return saved;
            }
        };
        executor = new TargetApiExecutor(fakeRepo, JsonMapper.builder().build());
    }

    @AfterEach
    void tearDown() {
        if (executor != null) {
            executor.destroy();
        }
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void passesThroughUserJwtExtractsResponseAndRecordsMaskedAudit() {
        RenderedHttpRequest rendered = new RenderedHttpRequest(
            HttpMethodType.GET,
            baseUrl + "/api/baosys-manager/v1/users",
            baseUrl + "/api/baosys-manager/v1/users",
            Map.of(),
            Map.of(),
            null,
            null,
            Map.of("pass", "******"),
            List.of(),
            Map.of()
        );

        TargetApiExecutor.TargetExecutionResult ok = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                101L,
                null,
                1L,
                "MGR_USER_LIST",
                "MGR",
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                "valid-user-jwt",
                5000,
                "$.data",
                rendered,
                null,
                null,
                null
            )
        );

        assertThat(ok.success()).isTrue();
        assertThat(ok.httpStatus()).isEqualTo(200);
        assertThat(ok.auditId()).isEqualTo(1L);
        assertThat(receivedAuthHeader.get()).isEqualTo("Bearer valid-user-jwt");
        assertThat(ok.extractedResponse()).isInstanceOf(Map.class);
        assertThat(recordedAudits).hasSize(1);
        assertThat(recordedAudits.get(0).maskedRequestJson())
            .doesNotContain("valid-user-jwt")
            .contains("******");

        // 权限不足时返回 403 且记录失败审计。
        TargetApiExecutor.TargetExecutionResult denied = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                102L,
                null,
                1L,
                "MGR_USER_LIST",
                "MGR",
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                "no-perm-jwt",
                5000,
                "$.data",
                rendered,
                null,
                null,
                null
            )
        );
        assertThat(denied.success()).isFalse();
        assertThat(denied.httpStatus()).isEqualTo(403);
        assertThat(denied.errorMessage()).contains("权限不足");
        assertThat(recordedAudits).hasSize(2);
    }

    @Test
    void injectsStaticHeadersWithoutLeakingUserJwtAndSupportsExternalProtocols() {
        RenderedHttpRequest extReq = new RenderedHttpRequest(
            HttpMethodType.GET,
            baseUrl + "/external/orders",
            baseUrl + "/external/orders",
            Map.of("X-Api-Key", "should-be-overridden", "X-Custom", "trace"),
            Map.of("X-Api-Key", "should-be-overridden", "X-Custom", "trace"),
            null,
            null,
            Map.of(),
            List.of(),
            Map.of()
        );

        TargetApiExecutor.TargetExecutionResult customOk = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                101L,
                null,
                null,
                "EXT_ORDERS",
                "ERP",
                TargetAuthMode.STATIC_HEADER,
                "internal-user-jwt-must-not-leak",
                Map.of("Authorization", "Bearer ext-static-token", "X-Api-Key", "real-secret-key"),
                TargetResponseProtocol.CUSTOM_SUCCESS_CODE,
                "0,200",
                5000,
                "$.data",
                extReq,
                null,
                null,
                null
            )
        );
        assertThat(customOk.success()).isTrue();
        assertThat(customOk.bizCode()).isEqualTo("0");
        assertThat(receivedAuthHeader.get()).isEqualTo("Bearer ext-static-token");
        assertThat(receivedApiKeyHeader.get()).isEqualTo("real-secret-key");
        assertThat(recordedAudits.get(0).maskedRequestJson())
            .doesNotContain("ext-static-token")
            .doesNotContain("real-secret-key")
            .doesNotContain("internal-user-jwt-must-not-leak")
            .contains("******");

        // HTTP_STATUS_ONLY 忽略外部字符串 code="200" 按 HTTP 2xx 判成功。
        RenderedHttpRequest strCodeReq = new RenderedHttpRequest(
            HttpMethodType.GET,
            baseUrl + "/external/string-code",
            baseUrl + "/external/string-code",
            Map.of(),
            Map.of(),
            null,
            null,
            Map.of(),
            List.of(),
            Map.of()
        );
        TargetApiExecutor.TargetExecutionResult httpOnly = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                101L,
                null,
                null,
                "EXT_STR_CODE",
                "ERP",
                TargetAuthMode.NONE,
                "internal-jwt",
                Map.of(),
                TargetResponseProtocol.HTTP_STATUS_ONLY,
                null,
                5000,
                null,
                strCodeReq,
                null,
                null,
                null
            )
        );
        assertThat(httpOnly.success()).isTrue();

        // BAOSYS_STANDARD 下字符串 code="200" 不等于 SUCCESS，判定失败。
        TargetApiExecutor.TargetExecutionResult baosysStrict = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                101L,
                null,
                null,
                "EXT_STR_CODE",
                "ERP",
                TargetAuthMode.NONE,
                null,
                Map.of(),
                TargetResponseProtocol.BAOSYS_STANDARD,
                null,
                5000,
                null,
                strCodeReq,
                null,
                null,
                null
            )
        );
        assertThat(baosysStrict.success()).isFalse();
        assertThat(baosysStrict.bizCode()).isEqualTo("200");
    }

    @Test
    void reusesCachedRestClientForSameClampedTimeout() {
        assertThat(executor.resolveClient(5000)).isSameAs(executor.resolveClient(5000));
        assertThat(executor.resolveClient(100)).isSameAs(executor.resolveClient(1000));
        assertThat(executor.resolveClient(999_999)).isSameAs(executor.resolveClient(120_000));
        assertThat(executor.resolveClient(5000)).isNotSameAs(executor.resolveClient(8000));
    }
}
