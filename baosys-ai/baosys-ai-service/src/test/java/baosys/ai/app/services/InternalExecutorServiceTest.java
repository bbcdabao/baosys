package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.app.error.AiBusinessException;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.ai.infra.template.WorkflowStepExecutor;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.ai.infra.workflow.WidgetOptionLoader;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class InternalExecutorServiceTest {

    private HttpServer mockTargetServer;
    private SensitiveSlotVault vault;
    private List<InvocationAuditEntity> audits;
    private AtomicReference<String> capturedAuthHeader;
    private AtomicReference<String> capturedBody;
    private InternalExecutorService service;

    @BeforeEach
    void setUp() throws IOException {
        JsonMapper mapper = JsonMapper.builder().build();
        audits = new ArrayList<>();
        capturedAuthHeader = new AtomicReference<>();
        capturedBody = new AtomicReference<>();

        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        vault = new SensitiveSlotVault(new AesGcmCryptoService(cryptoProps));

        mockTargetServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockTargetServer.createContext("/api/baosys-manager/v1/users", exchange -> {
            capturedAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(body);
            if (body.contains("\"name\":\"dup_user\"")) {
                byte[] dup = "{\"code\":\"USER_409_001\",\"message\":\"账户名已存在\"}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(409, dup.length);
                exchange.getResponseBody().write(dup);
                exchange.close();
                return;
            }
            byte[] ok = "{\"code\":\"SUCCESS\",\"data\":{\"id\":99,\"name\":\"demo_ops\"}}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        mockTargetServer.start();

        String baseUrl = "http://127.0.0.1:" + mockTargetServer.getAddress().getPort();
        TargetServiceEntity mgrSvc = new TargetServiceEntity(
            1L, "MGR", "Manager", "MGR", baseUrl,
            TargetAuthMode.USER_JWT_PASSTHROUGH, 5000, true, 1L, OffsetDateTime.now(), OffsetDateTime.now()
        );
        TargetServiceRepository targetRepo = new TargetServiceRepository(null) {
            @Override
            public Optional<TargetServiceEntity> findById(long id) {
                return id == 1L ? Optional.of(mgrSvc) : Optional.empty();
            }

            @Override
            public Optional<TargetServiceEntity> findByServiceCode(String code) {
                return "MGR".equals(code) ? Optional.of(mgrSvc) : Optional.empty();
            }
        };

        ApiTemplateEntity createUserTemplate = new ApiTemplateEntity(
            10L, "mgr_create_user", "创建用户", "MGR", 1L,
            "创建系统账户", "[\"创建账号\"]", "MGR:user:add",
            HttpMethodType.POST, "/api/baosys-manager/v1/users",
            "{}", "{}", "{\"name\":\"{{username}}\",\"password\":\"{{password}}\"}",
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.ONE_BY_ONE,
            RiskLevel.WRITE, true, "确认创建？", "[]", "data",
            ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 1L,
            OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );
        List<ApiTemplateSlotEntity> slots = List.of(
            new ApiTemplateSlotEntity(
                1L, 10L, "username", "账户名", SlotValueType.STRING,
                true, 10, null, null, "{}", null, false, null
            ),
            new ApiTemplateSlotEntity(
                2L, 10L, "password", "初始密码", SlotValueType.PASSWORD,
                true, 20, null, null, "{}", null, true, null
            )
        );
        ApiTemplateRepository tplRepo = new ApiTemplateRepository(null) {
            @Override
            public Optional<ApiTemplateEntity> findById(long id) {
                return id == 10L ? Optional.of(createUserTemplate) : Optional.empty();
            }

            @Override
            public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
                return templateId == 10L ? slots : List.of();
            }
        };

        AtomicLong auditSeq = new AtomicLong(1L);
        InvocationAuditRepository auditRepo = new InvocationAuditRepository(null) {
            @Override
            public InvocationAuditEntity insert(InvocationAuditEntity entity) {
                InvocationAuditEntity saved = new InvocationAuditEntity(
                    auditSeq.getAndIncrement(),
                    entity.traceId(),
                    entity.accountId(),
                    entity.conversationId(),
                    entity.templateId(),
                    entity.templateCode(),
                    entity.targetSystemCode(),
                    entity.httpMethod(),
                    entity.resolvedUrl(),
                    entity.maskedRequestJson(),
                    entity.httpStatus(),
                    entity.success(),
                    entity.errorCode(),
                    entity.errorMessage(),
                    entity.latencyMs(),
                    entity.llmModelUsed(),
                    entity.promptTokens(),
                    entity.completionTokens(),
                    OffsetDateTime.now()
                );
                audits.add(saved);
                return saved;
            }
        };

        SafeTemplateRenderer renderer = new SafeTemplateRenderer(mapper);
        TargetApiExecutor targetExec = new TargetApiExecutor(auditRepo, mapper);
        WorkflowStepExecutor stepExec = new WorkflowStepExecutor(targetRepo, renderer, targetExec, mapper);
        WidgetOptionLoader widgetLoader = new WidgetOptionLoader(targetRepo, targetExec, mapper);

        service = new InternalExecutorService(
            tplRepo, targetRepo, renderer, targetExec, stepExec, vault, widgetLoader, mapper
        );
    }

    @AfterEach
    void tearDown() {
        if (mockTargetServer != null) {
            mockTargetServer.stop(0);
        }
    }

    @Test
    void preservesVaultTicketOn409FailureAndDestroysAfterSuccessfulRetry() {
        String ticket = vault.putForTicket(101L, "sess-create", "password", "Str0ng!Pass");

        // 1. 首次提交冲突用户名 -> 返回 409，密码票据保留供单槽位回退重试
        var firstAttempt = service.executeTemplateSteps(
            new InternalExecutorService.TemplateExecutionCommand(
                101L, 1L, "sess-create", 10L,
                Map.of("username", "dup_user", "password", ticket),
                "qwen-plus", false
            ),
            "jwt-user-token-101"
        );
        assertThat(firstAttempt.success()).isFalse();
        assertThat(firstAttempt.httpStatus()).isEqualTo(409);
        assertThat(firstAttempt.bizCode()).isEqualTo("USER_409_001");
        assertThat(capturedAuthHeader.get()).isEqualTo("Bearer jwt-user-token-101");
        assertThat(capturedBody.get()).contains("\"password\":\"Str0ng!Pass\"");
        assertThat(vault.hasValidTicket(101L, "sess-create", ticket)).isTrue();

        // 2. 审计记录必须完全脱敏，严禁包含密码明文
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).maskedRequestJson()).doesNotContain("Str0ng!Pass");
        assertThat(audits.get(0).maskedRequestJson()).contains("******");

        // 3. 修改用户名后重试成功 -> 自动焚毁密码保险箱票据
        var retryAttempt = service.executeTemplateSteps(
            new InternalExecutorService.TemplateExecutionCommand(
                101L, 1L, "sess-create", 10L,
                Map.of("username", "demo_ops", "password", ticket),
                "qwen-plus", false
            ),
            "jwt-user-token-101"
        );
        assertThat(retryAttempt.success()).isTrue();
        assertThat(retryAttempt.httpStatus()).isEqualTo(200);
        assertThat(retryAttempt.auditId()).isNotNull();
        assertThat(vault.hasValidTicket(101L, "sess-create", ticket)).isFalse();
        assertThat(audits.get(1).maskedRequestJson()).doesNotContain("Str0ng!Pass");
    }

    @Test
    void executesGenericControlledHttpAndConsumesTicketImmediately() {
        String ticket = vault.putForTicket(101L, "sess-http", "password", "OneTime#99");
        var res = service.executeTargetHttp(
            new InternalExecutorService.HttpExecutionCommand(
                101L, 2L, "sess-http", "MGR", "wf:create_user",
                HttpMethodType.POST, "/api/baosys-manager/v1/users",
                Map.of(), Map.of(),
                "{\"name\":\"{{username}}\",\"password\":\"{{password}}\"}",
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                Map.of("username", "demo_ops", "password", ticket),
                List.of("password"), "data", "qwen-plus", true
            ),
            "jwt-user-token-101"
        );

        assertThat(res.success()).isTrue();
        assertThat(res.httpStatus()).isEqualTo(200);
        assertThat(vault.hasValidTicket(101L, "sess-http", ticket)).isFalse();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).maskedRequestJson()).doesNotContain("OneTime#99");
    }

    @Test
    void blocksProtectedActuatorPathInGenericControlledHttp() {
        assertThatThrownBy(() -> service.executeTargetHttp(
            new InternalExecutorService.HttpExecutionCommand(
                101L, 3L, "sess-blocked", "MGR", "wf:probe_actuator",
                HttpMethodType.GET, "/actuator/env",
                Map.of(), Map.of(), null,
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                Map.of(), List.of(), null, null, false
            ),
            "jwt-user-token-101"
        ))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_403_102");
    }
}
