package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.InputMode;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetType;
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStatus;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.model.LlmChatClient;
import baosys.ai.infra.model.LlmChatRequest;
import baosys.ai.infra.model.LlmChatResult;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.ChatMessageEntity;
import baosys.ai.infra.persistence.ConversationEntity;
import baosys.ai.infra.persistence.ConversationRepository;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ChatWorkflowAppServiceTest {

    private HttpServer mockManagerServer;
    private String mockBaseUrl;
    private JsonMapper mapper;
    private InMemoryConversationRepo convRepo;
    private List<InvocationAuditEntity> audits;
    private SensitiveSlotVault vault;
    private AtomicReference<String> lastCreateBody;
    private AtomicReference<String> lastLlmSystemPrompt;
    private AtomicInteger llmCallCount;
    private List<String> scriptedLlmOutputs;
    private ChatWorkflowAppService service;

    @BeforeEach
    void setUp() throws IOException {
        mapper = JsonMapper.builder().build();
        audits = new ArrayList<>();
        lastCreateBody = new AtomicReference<>();
        lastLlmSystemPrompt = new AtomicReference<>();
        llmCallCount = new AtomicInteger();
        scriptedLlmOutputs = new ArrayList<>();

        mockManagerServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockManagerServer.createContext("/api/baosys-manager/v1/users", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                lastCreateBody.set(body);
                if (body.contains("\"name\":\"zhangsan\"")) {
                    byte[] dup = "{\"code\":\"USER_409_001\",\"message\":\"账户名已存在\"}"
                        .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(409, dup.length);
                    exchange.getResponseBody().write(dup);
                    exchange.close();
                    return;
                }
                byte[] created = "{\"code\":\"SUCCESS\",\"data\":{\"id\":88,\"name\":\"lisi\"}}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, created.length);
                exchange.getResponseBody().write(created);
                exchange.close();
                return;
            }
            if ("GET".equals(exchange.getRequestMethod())) {
                byte[] detail = "{\"code\":\"SUCCESS\",\"data\":{\"id\":88,\"name\":\"lisi\",\"enabled\":true}}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, detail.length);
                exchange.getResponseBody().write(detail);
                exchange.close();
                return;
            }
            if ("DELETE".equals(exchange.getRequestMethod())) {
                byte[] ok = "{\"code\":\"SUCCESS\",\"data\":null}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, ok.length);
                exchange.getResponseBody().write(ok);
                exchange.close();
            }
        });
        mockManagerServer.createContext("/api/baosys-manager/v1/login-sessions", exchange -> {
            byte[] list = """
                {
                  "code": "SUCCESS",
                  "data": {
                    "total": 2,
                    "items": [
                      {"id": 501, "userId": 10, "userName": "张三", "loginClient": "browser-pc"},
                      {"id": 502, "userId": 10, "userName": "张三", "loginClient": "browser-mobile"}
                    ]
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, list.length);
            exchange.getResponseBody().write(list);
            exchange.close();
        });
        mockManagerServer.start();
        mockBaseUrl = "http://127.0.0.1:" + mockManagerServer.getAddress().getPort();

        convRepo = new InMemoryConversationRepo();
        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        AesGcmCryptoService crypto = new AesGcmCryptoService(cryptoProps);
        vault = new SensitiveSlotVault(crypto);

        ApiTemplateRepository tplRepo = buildTemplateRepo();
        TargetServiceRepository svcRepo = new TargetServiceRepository(null) {
            @Override
            public Optional<TargetServiceEntity> findById(long id) {
                return Optional.of(new TargetServiceEntity(
                    1L, "MGR_GATEWAY", "Manager", "MGR", mockBaseUrl,
                    TargetAuthMode.USER_JWT_PASSTHROUGH, 5000, true, 101L,
                    OffsetDateTime.now(), OffsetDateTime.now()
                ));
            }
        };
        ModelProviderRepository modelRepo = new ModelProviderRepository(null) {
            @Override
            public List<ModelProviderEntity> findActiveByTypeOrdered(ModelType type) {
                return List.of(new ModelProviderEntity(
                    1L, "qwen-plus", "Qwen Plus", ModelType.LLM, ModelProtocol.OPENAI_COMPATIBLE,
                    "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus",
                    crypto.encrypt("sk-test"), "sk-t****est", "{}", "{}", true, 10, true,
                    101L, OffsetDateTime.now(), OffsetDateTime.now()
                ));
            }
        };
        ModelRoutingService routing = new ModelRoutingService(modelRepo, crypto, mapper);
        LlmChatClient stubLlm = (ResolvedModel model, LlmChatRequest req) -> {
            int idx = llmCallCount.getAndIncrement();
            lastLlmSystemPrompt.set(req.messages().get(0).content());
            String out = idx < scriptedLlmOutputs.size() ? scriptedLlmOutputs.get(idx) : "操作已完成。";
            return new LlmChatResult(out, model.modelName(), 100, 30);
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

        service = new ChatWorkflowAppService(
            convRepo,
            tplRepo,
            svcRepo,
            routing,
            stubLlm,
            new SafeTemplateRenderer(mapper),
            new TargetApiExecutor(auditRepo, mapper),
            vault,
            mapper
        );
    }

    @AfterEach
    void tearDown() {
        if (mockManagerServer != null) {
            mockManagerServer.stop(0);
        }
    }

    @Test
    void guidesCreateAccountWithSecurePassword409FallbackAndFinalSuccess() {
        scriptedLlmOutputs.add("{\"action\":\"MATCH_TEMPLATE\",\"templateCode\":\"MGR_USER_CREATE\",\"extractedSlots\":{}}");
        scriptedLlmOutputs.add("{\"intent\":\"PROVIDE_SLOTS\",\"slots\":{\"name\":\"zhangsan\"}}");
        // 注意：第 3 轮提交密码通过 secure-slot 不消耗 LLM！
        scriptedLlmOutputs.add("{\"intent\":\"PROVIDE_SLOTS\",\"slots\":{\"defaultSystemType\":\"AI\",\"permissions\":[\"AI\",\"AI:chat:use\"]}}");
        // 409 回退到 name 后，用户输入 lisi：
        scriptedLlmOutputs.add("{\"intent\":\"PROVIDE_SLOTS\",\"slots\":{\"name\":\"lisi\"}}");
        // 最终口语总结：
        scriptedLlmOutputs.add("账户 lisi 已创建成功，用户编号 88。");

        Set<String> perms = Set.of("AI", "AI:chat:use", "MGR", "MGR:user:add");

        // 1. 用户说“帮我创建一个账户” -> 进入引导，询问 name。
        ChatTurnResponse t1 = service.handleTurn(
            101L, "jwt-admin", perms,
            new ChatTurnRequest(null, "MGR", "帮我创建一个账户", InputMode.TEXT, null, false)
        );
        assertThat(t1.workflow().status()).isEqualTo(WorkflowStatus.SLOT_COLLECTING);
        assertThat(t1.workflow().currentSlotKey()).isEqualTo("name");
        assertThat(t1.replyText()).contains("登录名称");

        String sid = t1.sessionUuid();

        // 2. 用户答“zhangsan” -> 聚焦敏感密码槽位 pass。
        ChatTurnResponse t2 = service.handleTurn(
            101L, "jwt-admin", perms,
            new ChatTurnRequest(sid, "MGR", "zhangsan", InputMode.TEXT, null, false)
        );
        assertThat(t2.workflow().currentSlotKey()).isEqualTo("pass");
        assertThat(t2.workflow().currentSlotSensitive()).isTrue();

        int callsBeforePassword = llmCallCount.get();

        // 3a. 提交过短密码触发校验拦截，不调用 LLM。
        ChatTurnResponse badPass = service.submitSecureSlot(
            101L, "jwt-admin", sid, new SubmitSecureSlotRequest("pass", "123")
        );
        assertThat(badPass.workflow().currentSlotKey()).isEqualTo("pass");
        assertThat(badPass.replyText()).contains("8");
        assertThat(llmCallCount.get()).isEqualTo(callsBeforePassword);

        // 3b. 提交合规密码 -> 推进到 defaultSystemType，仍不调用 LLM！
        ChatTurnResponse okPass = service.submitSecureSlot(
            101L, "jwt-admin", sid, new SubmitSecureSlotRequest("pass", "Secret123456")
        );
        assertThat(okPass.workflow().currentSlotKey()).isEqualTo("defaultSystemType");
        assertThat(llmCallCount.get()).isEqualTo(callsBeforePassword);

        // 4. 用户一次性提供默认子系统与权限 -> 进入二次确认 WAITING_CONFIRM，密码脱敏。
        ChatTurnResponse t4 = service.handleTurn(
            101L, "jwt-admin", perms,
            new ChatTurnRequest(sid, "MGR", "默认进 AI，给 AI 助手权限", InputMode.TEXT, null, false)
        );
        assertThat(t4.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);
        assertThat(t4.workflow().pendingConfirmation().maskedParams().get("pass")).isEqualTo("已安全录入");
        assertThat(t4.replyText()).doesNotContain("Secret123456");

        // 5. 确认执行 -> 模拟返回 409 重名 -> 自动保留密码并回退到 name 槽位！
        ChatTurnResponse t5 = service.confirmExecution(101L, "jwt-admin", sid);
        assertThat(t5.executed()).isTrue();
        assertThat(t5.executionSuccess()).isFalse();
        assertThat(t5.executionHttpStatus()).isEqualTo(409);
        assertThat(t5.workflow().status()).isEqualTo(WorkflowStatus.SLOT_COLLECTING);
        assertThat(t5.workflow().currentSlotKey()).isEqualTo("name");
        assertThat(t5.replyText()).contains("已存在");
        assertThat(vault.contains(101L, sid, "pass")).isTrue();

        // 6. 改名为 lisi -> 再次确认 -> 执行成功，敏感保险箱立即焚毁，审计无明文密码！
        ChatTurnResponse t6 = service.handleTurn(
            101L, "jwt-admin", perms,
            new ChatTurnRequest(sid, "MGR", "那就叫 lisi", InputMode.TEXT, null, false)
        );
        assertThat(t6.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);

        ChatTurnResponse t7 = service.confirmExecution(101L, "jwt-admin", sid);
        assertThat(t7.executed()).isTrue();
        assertThat(t7.executionSuccess()).isTrue();
        assertThat(t7.workflow().status()).isEqualTo(WorkflowStatus.IDLE);
        assertThat(t7.replyText()).contains("lisi");
        assertThat(lastCreateBody.get()).contains("\"name\":\"lisi\"").contains("\"pass\":\"Secret123456\"");
        assertThat(vault.contains(101L, sid, "pass")).isFalse();
        assertThat(audits).allSatisfy(a -> assertThat(a.maskedRequestJson()).doesNotContain("Secret123456"));
        assertThat(convRepo.allMessages()).allSatisfy(m -> assertThat(m.content()).doesNotContain("Secret123456"));
    }

    @Test
    void filtersTemplatesByUserPermissionsAndSupportsLookupDisambiguation() {
        // 1. 权限前置过滤：无 MGR:user:add 权限时，Prompt 中不包含 MGR_USER_CREATE。
        scriptedLlmOutputs.add("{\"action\":\"FREE_CHAT\",\"reply\":\"您好，当前仅开放会话查询能力。\"}");
        service.handleTurn(
            102L, "jwt-limited", Set.of("AI", "AI:chat:use", "MGR:user:session:list"),
            new ChatTurnRequest(null, "MGR", "帮我创建用户", InputMode.TEXT, null, false)
        );
        assertThat(lastLlmSystemPrompt.get())
            .contains("MGR_SESSION_LIST")
            .doesNotContain("MGR_USER_CREATE");

        // 2. 联动查询消歧：“把张三踢下线” 自动查出 2 个会话 -> 选择第 2 个 -> 确认执行成功。
        scriptedLlmOutputs.add(
            "{\"action\":\"MATCH_TEMPLATE\",\"templateCode\":\"MGR_SESSION_KICK\",\"extractedSlots\":{},\"lookupKeyword\":\"张三\"}"
        );
        Set<String> kickPerms = Set.of("AI", "AI:chat:use", "MGR:user:session:list", "MGR:user:session:kick");
        ChatTurnResponse r1 = service.handleTurn(
            101L, "jwt-admin", kickPerms,
            new ChatTurnRequest(null, "MGR", "把张三踢下线", InputMode.TEXT, null, false)
        );
        assertThat(r1.workflow().status()).isEqualTo(WorkflowStatus.LOOKUP_DISAMBIGUATING);
        assertThat(r1.workflow().lookupCandidates()).hasSize(2);

        ChatTurnResponse r2 = service.handleTurn(
            101L, "jwt-admin", kickPerms,
            new ChatTurnRequest(r1.sessionUuid(), "MGR", "选第2个", InputMode.TEXT, null, false)
        );
        assertThat(r2.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);
        assertThat(r2.workflow().pendingConfirmation().maskedParams())
            .containsEntry("userId", 10)
            .containsEntry("loginId", 502);

        ChatTurnResponse r3 = service.confirmExecution(101L, "jwt-admin", r1.sessionUuid());
        assertThat(r3.executed()).isTrue();
        assertThat(r3.executionSuccess()).isTrue();
        assertThat(r3.replyText()).contains("502");
    }

    @Test
    void supportsMiniFormWidgetSubmitEditSlotReopenAndMultiStepWorkflowExecution() {
        scriptedLlmOutputs.add("{\"action\":\"MATCH_TEMPLATE\",\"templateCode\":\"MGR_ONBOARD_FLOW\",\"extractedSlots\":{}}");
        scriptedLlmOutputs.add("已通过 2 步工作流创建并核验账户 lisi。");

        Set<String> perms = Set.of("AI", "AI:chat:use", "MGR", "MGR:user:add");
        ChatTurnResponse t1 = service.handleTurn(
            101L, "jwt-admin", perms,
            new ChatTurnRequest(null, "MGR", "用表单创建一个账户并核验", InputMode.TEXT, null, false)
        );
        assertThat(t1.workflow().status()).isEqualTo(WorkflowStatus.SLOT_COLLECTING);
        assertThat(t1.workflow().activeWidget()).isNotNull();
        assertThat(t1.workflow().activeWidget().mode()).isEqualTo("MINI_FORM");
        assertThat(t1.workflow().activeWidget().fields()).hasSize(3);
        assertThat(t1.workflow().stepNames()).containsExactly("创建账户", "核验详情");

        String sid = t1.sessionUuid();
        int llmCallsAfterMatch = llmCallCount.get();

        // 通过统一小组件接口一次性提交普通槽位 + 敏感密码，完全不消耗 LLM！
        ChatTurnResponse t2 = service.submitWidgetInput(
            101L,
            "jwt-admin",
            sid,
            new SubmitWidgetInputRequest(
                Map.of("name", "lisi", "permissions", List.of("AI", "AI:chat:use")),
                Map.of("pass", "StrongPass99!")
            )
        );
        assertThat(llmCallCount.get()).isEqualTo(llmCallsAfterMatch);
        assertThat(t2.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);
        assertThat(t2.workflow().pendingConfirmation().stepSummaries()).hasSize(2);
        assertThat(t2.workflow().pendingConfirmation().maskedParams().get("pass")).isEqualTo("已安全录入");

        // 在确认卡点击修改权限 -> 切回权限单组件编辑。
        ChatTurnResponse editResp = service.reopenSlotForEdit(101L, "jwt-admin", sid, "permissions");
        assertThat(editResp.workflow().status()).isEqualTo(WorkflowStatus.SLOT_COLLECTING);
        assertThat(editResp.workflow().activeWidget().mode()).isEqualTo("SINGLE");
        assertThat(editResp.workflow().activeWidget().fields().get(0).widgetType())
            .isEqualTo(SlotWidgetType.TREE_SELECT);

        ChatTurnResponse t3 = service.submitWidgetInput(
            101L,
            "jwt-admin",
            sid,
            new SubmitWidgetInputRequest(
                Map.of("permissions", List.of("MGR", "MGR:user:list")),
                Map.of()
            )
        );
        assertThat(t3.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);

        // 确认执行 2 步 REST 工作流：POST /users -> GET /users/88，且敏感密码自动焚毁。
        ChatTurnResponse done = service.confirmExecution(101L, "jwt-admin", sid);
        assertThat(done.executed()).isTrue();
        assertThat(done.executionSuccess()).isTrue();
        assertThat(done.stepResults()).hasSize(2);
        assertThat(done.stepResults().get(0).outputVariables()).containsEntry("createdUserId", 88);
        assertThat(done.stepResults().get(1).maskedUrl()).endsWith("/api/baosys-manager/v1/users/88");
        assertThat(vault.contains(101L, sid, "pass")).isFalse();
        assertThat(convRepo.allMessages()).allSatisfy(m -> assertThat(m.content()).doesNotContain("StrongPass99!"));
    }

    private ApiTemplateRepository buildTemplateRepo() {
        ApiTemplateEntity createTpl = new ApiTemplateEntity(
            1L, "MGR_USER_CREATE", "创建后台账户", "MGR", 1L, "创建新账户",
            "[\"帮我创建一个账户\"]", "MGR:user:add", HttpMethodType.POST,
            "/api/baosys-manager/v1/users", "{}", "{}",
            "{\"name\":\"{{name}}\",\"pass\":\"{{pass}}\",\"permissions\":{{permissions}},\"enabled\":{{enabled}},\"defaultSystemType\":\"{{defaultSystemType}}\"}",
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.ONE_BY_ONE, RiskLevel.WRITE,
            true, "即将创建账户 {{name}}，密码已安全录入，确认吗？",
            "[{\"httpStatus\":409,\"targetSlotKey\":\"name\",\"retryPrompt\":\"账户名 {{name}} 已存在，请换一个名称。\"}]",
            "$.data", ReplyMode.LLM_SUMMARY, "简短播报", null, null, null, 1, true, 101L,
            OffsetDateTime.now(), OffsetDateTime.now()
        );
        List<ApiTemplateSlotEntity> createSlots = List.of(
            new ApiTemplateSlotEntity(1L, 1L, "name", "账户名称", SlotValueType.STRING, true, 10, null, "请问新账户的登录名称叫什么？", "{\"maxLength\":32}", null, false, null),
            new ApiTemplateSlotEntity(2L, 1L, "pass", "初始密码", SlotValueType.PASSWORD, true, 20, null, "请设置初始密码", "{\"minLength\":8}", null, true, null),
            new ApiTemplateSlotEntity(3L, 1L, "defaultSystemType", "默认子系统", SlotValueType.ENUM, true, 30, null, "默认子系统是什么？", "{\"enumOptions\":[\"MGR\",\"AI\"]}", null, false, null),
            new ApiTemplateSlotEntity(4L, 1L, "permissions", "权限集合", SlotValueType.STRING_ARRAY, true, 40, null, "分配哪些权限？", "{}", null, false, null),
            new ApiTemplateSlotEntity(5L, 1L, "enabled", "是否启用", SlotValueType.BOOLEAN, false, 50, null, null, "{}", "true", false, null)
        );

        ApiTemplateEntity listSessTpl = new ApiTemplateEntity(
            2L, "MGR_SESSION_LIST", "查看在线会话", "MGR", 1L, "查看在线登录会话",
            "[\"谁在线\"]", "MGR:user:session:list", HttpMethodType.GET,
            "/api/baosys-manager/v1/login-sessions", "{\"userName\":\"{{userName}}\"}", "{}", null,
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.AUTO_SMART, RiskLevel.READ,
            false, null, "[]", "$.data", ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 101L,
            OffsetDateTime.now(), OffsetDateTime.now()
        );
        List<ApiTemplateSlotEntity> listSessSlots = List.of(
            new ApiTemplateSlotEntity(6L, 2L, "userName", "用户名", SlotValueType.STRING, false, 10, null, null, "{}", null, false, null)
        );

        ApiTemplateEntity kickTpl = new ApiTemplateEntity(
            3L, "MGR_SESSION_KICK", "强制下线会话", "MGR", 1L, "强制下线某用户的登录会话",
            "[\"把张三踢下线\"]", "MGR:user:session:kick", HttpMethodType.DELETE,
            "/api/baosys-manager/v1/users/{{userId}}/login-clients/{{loginId}}", "{}", "{}", null,
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.ONE_BY_ONE, RiskLevel.DANGEROUS,
            true, "确认下线用户 {{userId}} 的会话 {{loginId}} 吗？", "[]", "$",
            ReplyMode.DIRECT_TEMPLATE, null, "已将用户 {{userId}} 的会话 {{loginId}} 强制下线。",
            null, null, 1, true, 101L, OffsetDateTime.now(), OffsetDateTime.now()
        );
        List<ApiTemplateSlotEntity> kickSlots = List.of(
            new ApiTemplateSlotEntity(
                7L, 3L, "userId", "用户编号", SlotValueType.INTEGER, true, 10, null, "哪位用户？", "{}", null, false,
                "{\"lookupTemplateCode\":\"MGR_SESSION_LIST\",\"queryParamKey\":\"userName\",\"valuePath\":\"$.items[*].userId\",\"labelPath\":\"$.items[*].userName\"}"
            ),
            new ApiTemplateSlotEntity(
                8L, 3L, "loginId", "会话编号", SlotValueType.INTEGER, true, 20, null, "哪个会话？", "{}", null, false,
                "{\"lookupTemplateCode\":\"MGR_SESSION_LIST\",\"queryParamKey\":\"userName\",\"valuePath\":\"$.items[*].id\",\"labelPath\":\"$.items[*].loginClient\"}"
            )
        );

        String onboardStepsJson = """
            [
              {
                "stepKey": "create_user",
                "name": "创建账户",
                "httpMethod": "POST",
                "pathTemplate": "/api/baosys-manager/v1/users",
                "queryTemplate": {},
                "headersTemplate": {},
                "bodyTemplate": "{\\"name\\":\\"{{name}}\\",\\"pass\\":\\"{{pass}}\\",\\"permissions\\":{{permissions}}}",
                "responseExtractPath": "$.data",
                "outputMappings": {"createdUserId": "$.id"},
                "continueOnError": false
              },
              {
                "stepKey": "verify_user",
                "name": "核验详情",
                "httpMethod": "GET",
                "pathTemplate": "/api/baosys-manager/v1/users/{{createdUserId}}",
                "queryTemplate": {},
                "headersTemplate": {},
                "responseExtractPath": "$.data",
                "outputMappings": {},
                "continueOnError": false
              }
            ]
            """;
        ApiTemplateEntity onboardTpl = new ApiTemplateEntity(
            4L, "MGR_ONBOARD_FLOW", "微表单建号核验", "MGR", 1L, "用微表单建号并核验",
            "[\"用表单创建一个账户并核验\"]", "MGR:user:add", HttpMethodType.POST,
            "/api/baosys-manager/v1/users", "{}", "{}", null,
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.BATCH_MISSING, RiskLevel.WRITE,
            true, "确认执行 2 步工作流创建 {{name}} 吗？", "[]", "$.data",
            ReplyMode.LLM_SUMMARY, "简短播报", null, null, null, 1, true, 101L,
            OffsetDateTime.now(), OffsetDateTime.now(), onboardStepsJson
        );
        List<ApiTemplateSlotEntity> onboardSlots = List.of(
            new ApiTemplateSlotEntity(9L, 4L, "name", "账户名称", SlotValueType.STRING, true, 10, null, "账户名", "{}", null, false, null, null),
            new ApiTemplateSlotEntity(10L, 4L, "pass", "初始密码", SlotValueType.PASSWORD, true, 20, null, "密码", "{\"minLength\":8}", null, true, null, null),
            new ApiTemplateSlotEntity(
                11L, 4L, "permissions", "权限集合", SlotValueType.STRING_ARRAY, true, 30, null, "权限", "{}", null, false, null,
                "{\"widgetType\":\"TREE_SELECT\",\"options\":[{\"value\":\"MGR\",\"label\":\"管理\",\"children\":[{\"value\":\"MGR:user:list\",\"label\":\"查用户\"}]}]}"
            )
        );

        Map<Long, ApiTemplateEntity> byId = Map.of(
            1L, createTpl, 2L, listSessTpl, 3L, kickTpl, 4L, onboardTpl
        );
        Map<Long, List<ApiTemplateSlotEntity>> slotMap = Map.of(
            1L, createSlots, 2L, listSessSlots, 3L, kickSlots, 4L, onboardSlots
        );

        return new ApiTemplateRepository(null) {
            @Override
            public List<ApiTemplateEntity> findAllEnabled() {
                return List.of(createTpl, listSessTpl, kickTpl, onboardTpl);
            }

            @Override
            public Optional<ApiTemplateEntity> findById(long id) {
                return Optional.ofNullable(byId.get(id));
            }

            @Override
            public Optional<ApiTemplateEntity> findByTemplateCode(String code) {
                return byId.values().stream().filter(t -> t.templateCode().equals(code)).findFirst();
            }

            @Override
            public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
                return slotMap.getOrDefault(templateId, List.of());
            }
        };
    }

    private static final class InMemoryConversationRepo extends ConversationRepository {

        private final AtomicLong convSeq = new AtomicLong(1L);
        private final AtomicLong msgSeq = new AtomicLong(1L);
        private final Map<Long, ConversationEntity> convs = new LinkedHashMap<>();
        private final List<ChatMessageEntity> msgs = new ArrayList<>();

        InMemoryConversationRepo() {
            super(null);
        }

        List<ChatMessageEntity> allMessages() {
            return msgs;
        }

        @Override
        public Optional<ConversationEntity> findByUuidAndAccount(String sessionUuid, long accountId) {
            return convs.values().stream()
                .filter(c -> c.sessionUuid().equals(sessionUuid) && c.accountId() == accountId)
                .findFirst();
        }

        @Override
        public ConversationEntity insertConversation(ConversationEntity e) {
            long id = convSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            ConversationEntity saved = new ConversationEntity(
                id, e.sessionUuid(), e.accountId(), e.sourceSystemCode(), e.title(),
                e.workflowStatus(), e.activeTemplateId(), e.workflowStateJson(),
                e.expiresAt(), now, now
            );
            convs.put(id, saved);
            return saved;
        }

        @Override
        public ConversationEntity updateWorkflowState(
            long id,
            String title,
            WorkflowStatus status,
            Long activeTemplateId,
            String workflowStateJson,
            OffsetDateTime expiresAt
        ) {
            ConversationEntity prev = convs.get(id);
            ConversationEntity next = new ConversationEntity(
                prev.id(), prev.sessionUuid(), prev.accountId(), prev.sourceSystemCode(),
                title == null ? prev.title() : title, status, activeTemplateId,
                workflowStateJson, expiresAt, prev.createdAt(), OffsetDateTime.now()
            );
            convs.put(id, next);
            return next;
        }

        @Override
        public ChatMessageEntity insertMessage(
            long conversationId,
            String role,
            InputMode inputMode,
            String content,
            String metadataJson
        ) {
            ChatMessageEntity msg = new ChatMessageEntity(
                msgSeq.getAndIncrement(), conversationId, role, inputMode,
                content, metadataJson, OffsetDateTime.now()
            );
            msgs.add(msg);
            return msg;
        }

        @Override
        public List<ChatMessageEntity> findMessages(long conversationId, int limit) {
            return msgs.stream().filter(m -> m.conversationId() == conversationId).toList();
        }
    }
}
