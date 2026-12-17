package baosys.ai.infra.template;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WorkflowStepExecutorTest {

    private HttpServer mockServer;
    private String baseUrl;
    private JsonMapper mapper;
    private List<String> calledEndpoints;
    private List<InvocationAuditEntity> audits;
    private WorkflowStepExecutor stepExecutor;

    @BeforeEach
    void setUp() throws IOException {
        mapper = JsonMapper.builder().build();
        calledEndpoints = new ArrayList<>();
        audits = new ArrayList<>();

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/api/baosys-manager/v1/users", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            calledEndpoints.add(method + " " + path);
            byte[] resp;
            if ("POST".equals(method) && "/api/baosys-manager/v1/users".equals(path)) {
                resp = "{\"code\":\"SUCCESS\",\"data\":{\"id\":901,\"name\":\"demo_ops\"}}"
                    .getBytes(StandardCharsets.UTF_8);
            } else if ("GET".equals(method) && "/api/baosys-manager/v1/users/901".equals(path)) {
                resp = "{\"code\":\"SUCCESS\",\"data\":{\"id\":901,\"name\":\"demo_ops\",\"enabled\":true}}"
                    .getBytes(StandardCharsets.UTF_8);
            } else {
                resp = "{\"code\":\"NOT_FOUND\",\"message\":\"not found\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(404, resp.length);
                exchange.getResponseBody().write(resp);
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, resp.length);
            exchange.getResponseBody().write(resp);
            exchange.close();
        });
        mockServer.start();
        baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();

        TargetServiceRepository svcRepo = new TargetServiceRepository(null) {
            @Override
            public Optional<TargetServiceEntity> findById(long id) {
                return Optional.of(new TargetServiceEntity(
                    1L, "MGR_GW", "Manager Gateway", "MGR", baseUrl,
                    TargetAuthMode.USER_JWT_PASSTHROUGH, 5000, true, 1L,
                    OffsetDateTime.now(), OffsetDateTime.now()
                ));
            }
        };
        InvocationAuditRepository auditRepo = new InvocationAuditRepository(null) {
            @Override
            public InvocationAuditEntity insert(InvocationAuditEntity e) {
                InvocationAuditEntity saved = new InvocationAuditEntity(
                    audits.size() + 1L, e.traceId(), e.accountId(), e.conversationId(),
                    e.templateId(), e.templateCode(), e.targetSystemCode(), e.httpMethod(),
                    e.resolvedUrl(), e.maskedRequestJson(), e.httpStatus(), e.success(),
                    e.errorCode(), e.errorMessage(), e.latencyMs(), e.llmModelUsed(),
                    e.promptTokens(), e.completionTokens(), OffsetDateTime.now()
                );
                audits.add(saved);
                return saved;
            }
        };
        stepExecutor = new WorkflowStepExecutor(
            svcRepo,
            new SafeTemplateRenderer(mapper),
            new TargetApiExecutor(auditRepo, mapper),
            mapper
        );
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    void executesMultiStepWorkflowPassesOutputVariablesAndHandlesConditionalSkip() {
        ApiTemplateEntity tpl = new ApiTemplateEntity(
            10L, "MGR_ONBOARD", "多步建号", "MGR", 1L, "建号并校验", "[]", "MGR:user:add",
            HttpMethodType.POST, "/api/baosys-manager/v1/users", "{}", "{}", null,
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.BATCH_MISSING, RiskLevel.WRITE,
            true, null, "[]", "$.data", ReplyMode.LLM_SUMMARY, null, null,
            null, null, 1, true, 1L, OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );

        List<SafeTemplateRenderer.SlotSpec> specs = List.of(
            new SafeTemplateRenderer.SlotSpec("name", "账户名", SlotValueType.STRING, true, Map.of(), null, false),
            new SafeTemplateRenderer.SlotSpec("pass", "密码", SlotValueType.PASSWORD, true, Map.of("minLength", 8), null, true),
            new SafeTemplateRenderer.SlotSpec("notify", "发送通知", SlotValueType.BOOLEAN, false, Map.of(), false, false)
        );

        List<WorkflowStepPayload> steps = List.of(
            new WorkflowStepPayload(
                "create_user", "创建账户", null, HttpMethodType.POST,
                "/api/baosys-manager/v1/users", Map.of(), Map.of(),
                "{\"name\":\"{{name}}\",\"pass\":\"{{pass}}\"}",
                null, "$.data", Map.of("createdUserId", "$.id"), null, null, false
            ),
            new WorkflowStepPayload(
                "verify_user", "核验账户详情", null, HttpMethodType.GET,
                "/api/baosys-manager/v1/users/{{createdUserId}}", Map.of(), Map.of(),
                null, null, "$.data", Map.of(), null, null, false
            ),
            new WorkflowStepPayload(
                "optional_notify", "可选通知", null, HttpMethodType.POST,
                "/api/baosys-manager/v1/users/{{createdUserId}}/notify", Map.of(), Map.of(),
                null, null, "$.data", Map.of(), "notify", "true", true
            )
        );

        // 1. 仅预览（Dry-Run preview）不发真实 HTTP 请求。
        WorkflowStepExecutor.MultiStepExecutionResult preview = stepExecutor.executeSteps(
            tpl, steps, specs,
            Map.of("name", "demo_ops", "pass", "Secret123456", "notify", false),
            101L, null, "jwt-token", null, false
        );
        assertThat(preview.success()).isTrue();
        assertThat(calledEndpoints).isEmpty();
        assertThat(preview.stepResults()).hasSize(3);
        assertThat(preview.stepResults().get(0).maskedBody()).doesNotContain("Secret123456");
        assertThat(preview.stepResults().get(2).skipped()).isTrue();

        // 2. 真实顺序执行：Step1 产出 createdUserId=901 -> Step2 成功查询 /users/901 -> Step3 按条件跳过。
        WorkflowStepExecutor.MultiStepExecutionResult actual = stepExecutor.executeSteps(
            tpl, steps, specs,
            Map.of("name", "demo_ops", "pass", "Secret123456", "notify", false),
            101L, 1L, "jwt-token", "qwen-plus", true
        );
        assertThat(actual.success()).isTrue();
        assertThat(calledEndpoints).containsExactly(
            "POST /api/baosys-manager/v1/users",
            "GET /api/baosys-manager/v1/users/901"
        );
        assertThat(audits).hasSize(2);
        assertThat(audits.get(0).maskedRequestJson()).doesNotContain("Secret123456");
        assertThat(actual.stepResults().get(0).outputVariables()).containsEntry("createdUserId", 901);
        assertThat(actual.stepResults().get(1).success()).isTrue();
        assertThat(actual.stepResults().get(2).skipped()).isTrue();
    }
}
