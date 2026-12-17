package baosys.ai.infra.template;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.TargetAuthMode;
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
    private TargetApiExecutor executor;

    @BeforeEach
    void setUp() throws IOException {
        recordedAudits = new ArrayList<>();
        receivedAuthHeader = new AtomicReference<>();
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
    void reusesCachedRestClientForSameClampedTimeout() {
        assertThat(executor.resolveClient(5000)).isSameAs(executor.resolveClient(5000));
        assertThat(executor.resolveClient(100)).isSameAs(executor.resolveClient(1000));
        assertThat(executor.resolveClient(999_999)).isSameAs(executor.resolveClient(120_000));
        assertThat(executor.resolveClient(5000)).isNotSameAs(executor.resolveClient(8000));
    }
}
