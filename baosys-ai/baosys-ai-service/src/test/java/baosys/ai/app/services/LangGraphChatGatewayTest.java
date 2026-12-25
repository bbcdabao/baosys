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
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStatus;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.api.module.responses.ConversationDetailResponse;
import baosys.ai.api.module.responses.WorkflowStateView;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.ChatMessageEntity;
import baosys.ai.infra.persistence.ConversationEntity;
import baosys.ai.infra.persistence.ConversationRepository;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeChatPayload;
import baosys.ai.infra.runtime.RuntimeResumePayload;
import baosys.ai.infra.runtime.RuntimeStreamEvent;
import baosys.ai.infra.runtime.RuntimeTemplateCatalogAssembler;
import baosys.ai.infra.runtime.RuntimeTurnResult;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LangGraphChatGatewayTest {

    private AiRuntimeProperties properties;
    private InMemoryConvRepo convRepo;
    private SensitiveSlotVault vault;
    private AtomicReference<RuntimeChatPayload> lastChatPayload;
    private AtomicReference<RuntimeResumePayload> lastResumePayload;
    private AtomicReference<String> deletedThreadId;
    private LangGraphChatGateway gateway;

    @BeforeEach
    void setUp() {
        properties = new AiRuntimeProperties();
        convRepo = new InMemoryConvRepo();
        lastChatPayload = new AtomicReference<>();
        lastResumePayload = new AtomicReference<>();
        deletedThreadId = new AtomicReference<>();

        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        vault = new SensitiveSlotVault(new AesGcmCryptoService(cryptoProps));

        JsonMapper mapper = JsonMapper.builder().build();
        AiRuntimeClient stubClient = new AiRuntimeClient(properties, mapper) {
            @Override
            public void streamChat(RuntimeChatPayload payload, Consumer<RuntimeStreamEvent> consumer) {
                lastChatPayload.set(payload);
                consumer.accept(new RuntimeStreamEvent("status", "{\"stage\":\"routing\"}"));
                consumer.accept(new RuntimeStreamEvent(
                    "node_event",
                    "{\"nodeId\":\"intent_router\",\"label\":\"意图路由分析\",\"state\":\"done\"}"
                ));
                consumer.accept(new RuntimeStreamEvent("delta", "{\"text\":\"流式\"}"));
                consumer.accept(new RuntimeStreamEvent("delta", "{\"text\":\"成功\"}"));
                consumer.accept(new RuntimeStreamEvent(
                    "done",
                    "{\"sessionUuid\":\"" + payload.sessionUuid() + "\",\"threadId\":\""
                        + payload.threadId() + "\",\"replyText\":\"流式成功\","
                        + "\"route\":\"direct_chat\",\"llmModelUsed\":\"qwen-plus\",\"nodeTraces\":[]}"
                ));
            }

            @Override
            public RuntimeTurnResult resumeChat(RuntimeResumePayload payload) {
                lastResumePayload.set(payload);
                boolean finished = "CONFIRM".equals(payload.action()) || "CANCEL".equals(payload.action());
                WorkflowStateView view = new WorkflowStateView(
                    finished ? WorkflowStatus.IDLE : WorkflowStatus.WAITING_CONFIRM,
                    "mgr_create_user",
                    "创建用户",
                    null,
                    null,
                    false,
                    List.of(),
                    List.of(),
                    null
                );
                return new RuntimeTurnResult(
                    payload.sessionUuid(),
                    payload.threadId(),
                    finished ? "操作已结束" : "请确认执行",
                    "subgraph_dispatch",
                    "qwen-plus",
                    List.of(),
                    !finished,
                    10L,
                    view,
                    "CONFIRM".equals(payload.action()),
                    "CONFIRM".equals(payload.action()) ? Boolean.TRUE : null,
                    "CONFIRM".equals(payload.action()) ? 200 : null,
                    null,
                    "CONFIRM".equals(payload.action()) ? 55L : null,
                    List.of()
                );
            }

            @Override
            public void deleteThreadBestEffort(String threadId) {
                deletedThreadId.set(threadId);
            }
        };
        ModelRoutingService stubModelRouting = new ModelRoutingService(null, null, mapper) {
            @Override
            public Optional<ResolvedModel> findModel(ModelType type, Long preferredId, Long templateId) {
                return Optional.of(new ResolvedModel(
                    1L,
                    "qwen",
                    ModelType.LLM,
                    ModelProtocol.OPENAI_COMPATIBLE,
                    "https://dashscope.aliyuncs.com/compatible-mode/v1",
                    "qwen-plus",
                    "sk-secret",
                    Map.of(),
                    Map.of()
                ));
            }
        };

        ApiTemplateEntity readTpl = new ApiTemplateEntity(
            1L, "mgr_list_users", "查看用户", "MGR", 1L,
            "查询用户列表", "[\"查看用户\"]", "MGR:user:list",
            HttpMethodType.GET, "/api/baosys-manager/v1/users",
            "{}", "{}", null, TargetAuthMode.USER_JWT_PASSTHROUGH,
            CollectionStrategy.ONE_BY_ONE, RiskLevel.READ, false, null, "[]", "data",
            ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 1L,
            OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );
        ApiTemplateEntity writeTpl = new ApiTemplateEntity(
            10L, "mgr_create_user", "创建用户", "MGR", 1L,
            "创建账户", "[\"创建账号\"]", "MGR:user:add",
            HttpMethodType.POST, "/api/baosys-manager/v1/users",
            "{}", "{}", "{}", TargetAuthMode.USER_JWT_PASSTHROUGH,
            CollectionStrategy.ONE_BY_ONE, RiskLevel.WRITE, true, null, "[]", "data",
            ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 1L,
            OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );
        ApiTemplateEntity adminOnlyTpl = new ApiTemplateEntity(
            20L, "mgr_delete_user", "删除用户", "MGR", 1L,
            "删除账户", "[\"删除账号\"]", "MGR:user:delete",
            HttpMethodType.DELETE, "/api/baosys-manager/v1/users/{{id}}",
            "{}", "{}", null, TargetAuthMode.USER_JWT_PASSTHROUGH,
            CollectionStrategy.ONE_BY_ONE, RiskLevel.DANGEROUS, true, null, "[]", "data",
            ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 1L,
            OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );
        ApiTemplateRepository tplRepo = new ApiTemplateRepository(null) {
            @Override
            public List<ApiTemplateEntity> findAllEnabled() {
                return List.of(readTpl, writeTpl, adminOnlyTpl);
            }

            @Override
            public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
                if (templateId == 10L) {
                    return List.of(new ApiTemplateSlotEntity(
                        1L, 10L, "password", "密码", SlotValueType.PASSWORD,
                        true, 10, null, null, "{}", null, true, null
                    ));
                }
                return List.of();
            }
        };
        RuntimeTemplateCatalogAssembler catalog = new RuntimeTemplateCatalogAssembler(tplRepo, null, mapper);
        gateway = new LangGraphChatGateway(
            stubClient, convRepo, stubModelRouting, catalog, vault, mapper
        );
    }

    @Test
    void listsRestoresInterruptedWorkflowViewAndDeletesSessionWithThreadCleanup() {
        ConversationEntity conv = convRepo.insertConversation(new ConversationEntity(
            0L, "lg-sess-manage", 101L, "MGR", "外包建号",
            WorkflowStatus.SLOT_COLLECTING, 10L, "{}", null, null, null,
            ConversationEntity.ENGINE_LANGGRAPH, "lg-sess-manage", null, null
        ));
        gateway.submitSecureSlot(
            101L, "jwt-101", Set.of("AI:chat:use", "MGR:user:add"),
            conv.sessionUuid(), new SubmitSecureSlotRequest("password", "SecretPass#2026")
        );

        assertThat(gateway.listSessions(101L, 10)).hasSize(1);
        ConversationDetailResponse detail = gateway.getSession(101L, conv.sessionUuid());
        assertThat(detail.workflow().status()).isEqualTo(WorkflowStatus.WAITING_CONFIRM);
        assertThat(detail.workflow().templateCode()).isEqualTo("mgr_create_user");
        assertThat(detail.messages()).hasSize(2);

        gateway.deleteSession(101L, conv.sessionUuid());
        assertThat(gateway.listSessions(101L, 10)).isEmpty();
        assertThat(deletedThreadId.get()).isEqualTo(conv.sessionUuid());
    }

    @Test
    void streamsLiveDeltasFiltersTemplatesByPermissionAndPersistsMessages() {
        List<String> deltas = new ArrayList<>();
        List<String> statuses = new ArrayList<>();
        AtomicReference<ChatTurnResponse> doneRef = new AtomicReference<>();

        gateway.streamTurn(
            101L,
            "user-jwt-abc",
            Set.of("AI:chat:use", "MGR:user:list", "MGR:user:add"),
            new ChatTurnRequest(null, "MGR", "测试流式", InputMode.VOICE, null, true),
            new LangGraphChatGateway.StreamSink() {
                @Override
                public void onStatus(Map<String, Object> statusPayload) {
                    statuses.add(String.valueOf(statusPayload.get("stage")));
                }

                @Override
                public void onNodeEvent(Map<String, Object> nodePayload) {
                    // verified via stream progression
                }

                @Override
                public void onDelta(String text) {
                    deltas.add(text);
                }

                @Override
                public void onDone(ChatTurnResponse response) {
                    doneRef.set(response);
                }

                @Override
                public void onError(String code, String message, String traceId) {
                    throw new AssertionError("Unexpected error: " + message);
                }
            }
        );

        // 验证权限前置过滤（MGR:user:delete 被剔除）及 TOOL / SUBGRAPH 自动分类
        RuntimeChatPayload sent = lastChatPayload.get();
        assertThat(sent.availableTemplates()).hasSize(2);
        assertThat(sent.availableTemplates().get(0).templateCode()).isEqualTo("mgr_list_users");
        assertThat(sent.availableTemplates().get(0).exposureMode()).isEqualTo("TOOL");
        assertThat(sent.availableTemplates().get(1).templateCode()).isEqualTo("mgr_create_user");
        assertThat(sent.availableTemplates().get(1).exposureMode()).isEqualTo("SUBGRAPH");

        assertThat(statuses).containsExactly("routing");
        assertThat(deltas).containsExactly("流式", "成功");
        assertThat(doneRef.get()).isNotNull();
        assertThat(doneRef.get().replyText()).isEqualTo("流式成功");

        ConversationEntity saved = convRepo.findByUuidAndAccount(doneRef.get().sessionUuid(), 101L)
            .orElseThrow();
        assertThat(saved.engineType()).isEqualTo(ConversationEntity.ENGINE_LANGGRAPH);
        List<ChatMessageEntity> msgs = convRepo.findMessages(saved.id(), 10);
        assertThat(msgs).hasSize(2);
        assertThat(msgs.get(1).metadataJson()).contains("LANGGRAPH");
    }

    @Test
    void bypassesPasswordPlaintextViaVaultTicketsOnSecureSlotWidgetAndConfirm() {
        ConversationEntity conv = convRepo.insertConversation(new ConversationEntity(
            0L, "lg-sess-1", 101L, "MGR", "建号",
            WorkflowStatus.SLOT_COLLECTING, 10L, "{}", null, null, null,
            ConversationEntity.ENGINE_LANGGRAPH, "lg-sess-1", null, null
        ));

        // 1. 密码旁路直传：Python 只收到 vault://tk_... 票据，绝无明文
        gateway.submitSecureSlot(
            101L, "jwt-101", Set.of("AI:chat:use", "MGR:user:add"),
            "lg-sess-1", new SubmitSecureSlotRequest("password", "SecretPass#2026")
        );
        RuntimeResumePayload resume1 = lastResumePayload.get();
        assertThat(resume1.action()).isEqualTo("SECURE_SLOT");
        assertThat(resume1.vaultTicket()).startsWith(SensitiveSlotVault.TICKET_PREFIX);
        assertThat(resume1.vaultTicket()).doesNotContain("SecretPass#2026");
        assertThat(vault.hasValidTicket(101L, "lg-sess-1", resume1.vaultTicket())).isTrue();

        // 2. 微表单小组件提交：敏感值同样转票据，消息历史严格脱敏
        gateway.submitWidgetInput(
            101L, "jwt-101", Set.of("AI:chat:use", "MGR:user:add"),
            "lg-sess-1",
            new SubmitWidgetInputRequest(Map.of("username", "demo_ops"), Map.of("password", "Another#2026"))
        );
        RuntimeResumePayload resume2 = lastResumePayload.get();
        assertThat(resume2.action()).isEqualTo("WIDGET_INPUT");
        assertThat(resume2.values()).containsEntry("username", "demo_ops");
        String widgetTicket = resume2.sensitiveTickets().get("password");
        assertThat(widgetTicket).startsWith(SensitiveSlotVault.TICKET_PREFIX);
        assertThat(convRepo.findMessages(conv.id(), 20))
            .allSatisfy(m -> assertThat(m.content()).doesNotContain("SecretPass#2026", "Another#2026"));

        // 3. 确认执行完成后自动焚毁保险箱中的票据
        ChatTurnResponse confirmResp = gateway.confirmExecution(
            101L, "jwt-101", Set.of("AI:chat:use", "MGR:user:add"), "lg-sess-1"
        );
        assertThat(confirmResp.executed()).isTrue();
        assertThat(confirmResp.auditId()).isEqualTo(55L);
        assertThat(vault.hasValidTicket(101L, "lg-sess-1", widgetTicket)).isFalse();
    }

    private static final class InMemoryConvRepo extends ConversationRepository {

        private final AtomicLong convSeq = new AtomicLong(1L);
        private final AtomicLong msgSeq = new AtomicLong(1L);
        private final Map<Long, ConversationEntity> convs = new LinkedHashMap<>();
        private final List<ChatMessageEntity> msgs = new ArrayList<>();

        InMemoryConvRepo() {
            super(null);
        }

        @Override
        public List<ConversationEntity> findByAccount(long accountId, int limit) {
            return convs.values().stream()
                .filter(c -> c.accountId() == accountId)
                .limit(limit)
                .toList();
        }

        @Override
        public Optional<ConversationEntity> findByUuidAndAccount(String sessionUuid, long accountId) {
            return convs.values().stream()
                .filter(c -> c.sessionUuid().equals(sessionUuid) && c.accountId() == accountId)
                .findFirst();
        }

        @Override
        public int deleteByUuidAndAccount(String sessionUuid, long accountId) {
            Optional<ConversationEntity> found = findByUuidAndAccount(sessionUuid, accountId);
            if (found.isEmpty()) {
                return 0;
            }
            convs.remove(found.get().id());
            return 1;
        }

        @Override
        public ConversationEntity insertConversation(ConversationEntity e) {
            long id = convSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            ConversationEntity saved = new ConversationEntity(
                id, e.sessionUuid(), e.accountId(), e.sourceSystemCode(), e.title(),
                e.workflowStatus(), e.activeTemplateId(), e.workflowStateJson(),
                e.expiresAt(), now, now, e.engineType(), e.threadId(),
                e.activeWorkflowId(), e.activeWorkflowVersion()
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
                workflowStateJson, expiresAt, prev.createdAt(), OffsetDateTime.now(),
                prev.engineType(), prev.threadId(), prev.activeWorkflowId(), prev.activeWorkflowVersion()
            );
            convs.put(id, next);
            return next;
        }

        @Override
        public ConversationEntity updateEngineBinding(
            long id,
            String engineType,
            String threadId,
            Long activeWorkflowId,
            Integer activeWorkflowVersion
        ) {
            ConversationEntity prev = convs.get(id);
            ConversationEntity next = new ConversationEntity(
                prev.id(), prev.sessionUuid(), prev.accountId(), prev.sourceSystemCode(),
                prev.title(), prev.workflowStatus(), prev.activeTemplateId(),
                prev.workflowStateJson(), prev.expiresAt(), prev.createdAt(), OffsetDateTime.now(),
                engineType, threadId, activeWorkflowId, activeWorkflowVersion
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
