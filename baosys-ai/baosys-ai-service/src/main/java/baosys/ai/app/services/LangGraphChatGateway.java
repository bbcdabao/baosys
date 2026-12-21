package baosys.ai.app.services;

import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.InputMode;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.payloads.WorkflowStatus;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.api.module.responses.KnowledgeCitation;
import baosys.ai.api.module.responses.WorkflowStateView;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ConversationEntity;
import baosys.ai.infra.persistence.ConversationRepository;
import baosys.ai.infra.persistence.KnowledgeBaseRepository;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeChatPayload;
import baosys.ai.infra.runtime.RuntimeKnowledgeBasePayload;
import baosys.ai.infra.runtime.RuntimeModelPayload;
import baosys.ai.infra.runtime.RuntimeResumePayload;
import baosys.ai.infra.runtime.RuntimeStreamEvent;
import baosys.ai.infra.runtime.RuntimeTemplateCatalogAssembler;
import baosys.ai.infra.runtime.RuntimeTemplatePayload;
import baosys.ai.infra.runtime.RuntimeTurnResult;
import baosys.ai.infra.runtime.RuntimeVisualWorkflowPayload;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.common.web.TraceIds;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 面向 Python LangGraph 执行面（{@code baosys-ai-runtime}）的对话控制面门面。
 *
 * <p>负责按灰度开关与会话引擎状态路由请求、按当前用户权限前置裁剪接口模板、
 * 托管敏感密码槽位票据（{@code vault://tk_...}）、透传用户 Bearer JWT 并在流结束时归档消息。</p>
 */
@Service
public class LangGraphChatGateway {

    private static final Logger LOG = LoggerFactory.getLogger(LangGraphChatGateway.class);
    private static final long WORKFLOW_TTL_MINUTES = 10L;
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final AiRuntimeProperties runtimeProperties;
    private final AiRuntimeClient runtimeClient;
    private final ConversationRepository conversationRepository;
    private final ModelRoutingService modelRoutingService;
    private final RuntimeTemplateCatalogAssembler templateCatalogAssembler;
    private final SensitiveSlotVault sensitiveVault;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final VisualWorkflowAppService visualWorkflowAppService;
    private final WorkflowRunAppService workflowRunAppService;
    private final ObjectMapper objectMapper;

    /**
     * 兼容 Phase 1 构造签名（不启用模板目录与票据化密码保险箱时的轻量测试构造）。
     */
    public LangGraphChatGateway(
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ConversationRepository conversationRepository,
        ModelRoutingService modelRoutingService,
        ObjectMapper objectMapper
    ) {
        this(
            runtimeProperties,
            runtimeClient,
            conversationRepository,
            modelRoutingService,
            null,
            null,
            null,
            null,
            null,
            objectMapper
        );
    }

    /**
     * 兼容 Phase 2 构造签名。
     */
    public LangGraphChatGateway(
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ConversationRepository conversationRepository,
        ModelRoutingService modelRoutingService,
        RuntimeTemplateCatalogAssembler templateCatalogAssembler,
        SensitiveSlotVault sensitiveVault,
        ObjectMapper objectMapper
    ) {
        this(
            runtimeProperties,
            runtimeClient,
            conversationRepository,
            modelRoutingService,
            templateCatalogAssembler,
            sensitiveVault,
            null,
            null,
            null,
            objectMapper
        );
    }

    /**
     * 兼容 Phase 3 构造签名。
     */
    public LangGraphChatGateway(
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ConversationRepository conversationRepository,
        ModelRoutingService modelRoutingService,
        RuntimeTemplateCatalogAssembler templateCatalogAssembler,
        SensitiveSlotVault sensitiveVault,
        KnowledgeBaseRepository knowledgeBaseRepository,
        ObjectMapper objectMapper
    ) {
        this(
            runtimeProperties,
            runtimeClient,
            conversationRepository,
            modelRoutingService,
            templateCatalogAssembler,
            sensitiveVault,
            knowledgeBaseRepository,
            null,
            null,
            objectMapper
        );
    }

    /**
     * 兼容 Phase 4 构造签名。
     */
    public LangGraphChatGateway(
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ConversationRepository conversationRepository,
        ModelRoutingService modelRoutingService,
        RuntimeTemplateCatalogAssembler templateCatalogAssembler,
        SensitiveSlotVault sensitiveVault,
        KnowledgeBaseRepository knowledgeBaseRepository,
        VisualWorkflowAppService visualWorkflowAppService,
        ObjectMapper objectMapper
    ) {
        this(
            runtimeProperties,
            runtimeClient,
            conversationRepository,
            modelRoutingService,
            templateCatalogAssembler,
            sensitiveVault,
            knowledgeBaseRepository,
            visualWorkflowAppService,
            null,
            objectMapper
        );
    }

    @Autowired
    public LangGraphChatGateway(
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ConversationRepository conversationRepository,
        ModelRoutingService modelRoutingService,
        RuntimeTemplateCatalogAssembler templateCatalogAssembler,
        SensitiveSlotVault sensitiveVault,
        KnowledgeBaseRepository knowledgeBaseRepository,
        VisualWorkflowAppService visualWorkflowAppService,
        WorkflowRunAppService workflowRunAppService,
        ObjectMapper objectMapper
    ) {
        this.runtimeProperties = runtimeProperties;
        this.runtimeClient = runtimeClient;
        this.conversationRepository = conversationRepository;
        this.modelRoutingService = modelRoutingService;
        this.templateCatalogAssembler = templateCatalogAssembler;
        this.sensitiveVault = sensitiveVault;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.visualWorkflowAppService = visualWorkflowAppService;
        this.workflowRunAppService = workflowRunAppService;
        this.objectMapper = objectMapper;
    }

    /**
     * 判断当前对话回合是否应由 LangGraph 执行面处理。
     */
    public boolean shouldHandle(long accountId, ChatTurnRequest request) {
        if (!runtimeProperties.isEnabled()) {
            return false;
        }
        if (request == null || request.sessionUuid() == null || request.sessionUuid().isBlank()) {
            return true;
        }
        return conversationRepository.findByUuidAndAccount(request.sessionUuid().trim(), accountId)
            .map(conv -> conv.isLangGraphEngine() || isIdleStatus(conv.workflowStatus()))
            .orElse(true);
    }

    /**
     * 判断指定会话是否已绑定至 LangGraph 引擎（供小组件提交、密码录入、确认与取消等端点分流）。
     */
    public boolean isLangGraphSession(long accountId, String sessionUuid) {
        if (!runtimeProperties.isEnabled() || sessionUuid == null || sessionUuid.isBlank()) {
            return false;
        }
        return conversationRepository.findByUuidAndAccount(sessionUuid.trim(), accountId)
            .map(ConversationEntity::isLangGraphEngine)
            .orElse(false);
    }

    public ChatTurnResponse handleTurn(
        long accountId,
        Set<String> permissions,
        ChatTurnRequest request
    ) {
        return handleTurn(accountId, "", permissions, request);
    }

    /**
     * 通过 LangGraph 执行面同步处理一轮对话。
     */
    public ChatTurnResponse handleTurn(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        ChatTurnRequest request
    ) {
        PreparedTurn prepared = prepareTurn(accountId, bearerToken, permissions, request);
        RuntimeTurnResult result = runtimeClient.executeTurn(prepared.payload());
        return finalizeAssistantMessage(accountId, prepared.conversation(), result);
    }

    public void streamTurn(
        long accountId,
        Set<String> permissions,
        ChatTurnRequest request,
        StreamSink sink
    ) {
        streamTurn(accountId, "", permissions, request, sink);
    }

    /**
     * 通过 LangGraph 执行面真流式处理一轮对话并实时回调前端事件接收器。
     */
    public void streamTurn(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        ChatTurnRequest request,
        StreamSink sink
    ) {
        PreparedTurn prepared = prepareTurn(accountId, bearerToken, permissions, request);
        StringBuilder deltaAccumulator = new StringBuilder();
        AtomicReference<RuntimeTurnResult> doneRef = new AtomicReference<>();
        AtomicBoolean errored = new AtomicBoolean(false);

        runtimeClient.streamChat(prepared.payload(), event -> handleStreamEvent(
            event,
            deltaAccumulator,
            doneRef,
            errored,
            sink
        ));

        if (errored.get()) {
            return;
        }

        RuntimeTurnResult finalResult = doneRef.get();
        if (finalResult == null) {
            finalResult = new RuntimeTurnResult(
                prepared.conversation().sessionUuid(),
                prepared.threadId(),
                deltaAccumulator.toString(),
                "direct_chat",
                prepared.primaryModel().modelName(),
                List.of()
            );
        } else if ((finalResult.replyText() == null || finalResult.replyText().isBlank())
            && deltaAccumulator.length() > 0) {
            finalResult = new RuntimeTurnResult(
                finalResult.sessionUuid(),
                finalResult.threadId(),
                deltaAccumulator.toString(),
                finalResult.route(),
                finalResult.llmModelUsed(),
                finalResult.safeNodeTraces(),
                finalResult.interrupted(),
                finalResult.activeTemplateId(),
                finalResult.activeWorkflowId(),
                finalResult.activeWorkflowVersion(),
                finalResult.workflow(),
                finalResult.executed(),
                finalResult.executionSuccess(),
                finalResult.executionHttpStatus(),
                finalResult.extractedData(),
                finalResult.auditId(),
                finalResult.safeStepResults(),
                finalResult.safeCitations()
            );
        }

        ChatTurnResponse response = finalizeAssistantMessage(accountId, prepared.conversation(), finalResult);
        sink.onDone(response);
    }

    /**
     * 敏感槽位旁路直传：明文密码加密存入 Java 内存保险箱换取一次性票据，
     * 仅将匿名票据 {@code vault://tk_...} 发给 LangGraph 恢复断点。
     */
    public ChatTurnResponse submitSecureSlot(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        String sessionUuid,
        SubmitSecureSlotRequest request
    ) {
        ConversationEntity conv = requireLangGraphConversation(accountId, sessionUuid);
        if (sensitiveVault == null) {
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_013",
                "敏感参数保险箱未初始化"
            );
        }
        String slotKey = request.slotKey().trim();
        String ticket = sensitiveVault.putForTicket(accountId, conv.sessionUuid(), slotKey, request.value());
        conversationRepository.insertMessage(
            conv.id(),
            "USER",
            InputMode.TEXT,
            "已安全录入敏感参数「" + slotKey + "」：******",
            "{}"
        );
        RuntimeResumePayload payload = buildResumePayload(
            accountId,
            bearerToken,
            permissions,
            conv,
            "SECURE_SLOT",
            null,
            slotKey,
            ticket,
            Map.of(),
            Map.of()
        );
        RuntimeTurnResult result = runtimeClient.resumeChat(payload);
        return finalizeAssistantMessage(accountId, conv, result);
    }

    /**
     * 交互式小组件/微表单提交：普通字段透传，敏感字段全部在 Java 侧转为保险箱匿名票据后再恢复断点。
     */
    public ChatTurnResponse submitWidgetInput(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        String sessionUuid,
        SubmitWidgetInputRequest request
    ) {
        ConversationEntity conv = requireLangGraphConversation(accountId, sessionUuid);
        Map<String, Object> safeValues = request.values() == null
            ? Map.of()
            : new LinkedHashMap<>(request.values());
        Map<String, String> sensitiveTickets = new LinkedHashMap<>();
        if (request.sensitiveValues() != null && !request.sensitiveValues().isEmpty()) {
            if (sensitiveVault == null) {
                throw new AiBusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_503_013",
                    "敏感参数保险箱未初始化"
                );
            }
            for (Map.Entry<String, String> entry : request.sensitiveValues().entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isBlank()) {
                    String ticket = sensitiveVault.putForTicket(
                        accountId,
                        conv.sessionUuid(),
                        entry.getKey().trim(),
                        entry.getValue()
                    );
                    if (ticket != null) {
                        sensitiveTickets.put(entry.getKey().trim(), ticket);
                    }
                }
            }
        }

        conversationRepository.insertMessage(
            conv.id(),
            "USER",
            InputMode.TEXT,
            formatMaskedWidgetAuditSummary(safeValues, sensitiveTickets),
            "{}"
        );

        RuntimeResumePayload payload = buildResumePayload(
            accountId,
            bearerToken,
            permissions,
            conv,
            "WIDGET_INPUT",
            null,
            null,
            null,
            safeValues,
            sensitiveTickets
        );
        RuntimeTurnResult result = runtimeClient.resumeChat(payload);
        return finalizeAssistantMessage(accountId, conv, result);
    }

    /**
     * 在确认卡阶段回退并重新编辑指定槽位。
     */
    public ChatTurnResponse reopenSlotForEdit(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        String sessionUuid,
        String slotKey
    ) {
        ConversationEntity conv = requireLangGraphConversation(accountId, sessionUuid);
        RuntimeResumePayload payload = buildResumePayload(
            accountId,
            bearerToken,
            permissions,
            conv,
            "EDIT_SLOT",
            null,
            slotKey.trim(),
            null,
            Map.of(),
            Map.of()
        );
        RuntimeTurnResult result = runtimeClient.resumeChat(payload);
        return finalizeAssistantMessage(accountId, conv, result);
    }

    /**
     * 二次确认高危/写操作执行。
     */
    public ChatTurnResponse confirmExecution(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        String sessionUuid
    ) {
        ConversationEntity conv = requireLangGraphConversation(accountId, sessionUuid);
        conversationRepository.insertMessage(conv.id(), "USER", InputMode.TEXT, "确认执行", "{}");
        RuntimeResumePayload payload = buildResumePayload(
            accountId,
            bearerToken,
            permissions,
            conv,
            "CONFIRM",
            null,
            null,
            null,
            Map.of(),
            Map.of()
        );
        RuntimeTurnResult result = runtimeClient.resumeChat(payload);
        return finalizeAssistantMessage(accountId, conv, result);
    }

    /**
     * 取消挂起中的工作流并立即焚毁会话内存密码保险箱。
     */
    public ChatTurnResponse cancelWorkflow(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        String sessionUuid
    ) {
        ConversationEntity conv = requireLangGraphConversation(accountId, sessionUuid);
        if (sensitiveVault != null) {
            sensitiveVault.clearSession(accountId, conv.sessionUuid());
        }
        conversationRepository.insertMessage(conv.id(), "USER", InputMode.TEXT, "取消操作", "{}");
        RuntimeResumePayload payload = buildResumePayload(
            accountId,
            bearerToken,
            permissions,
            conv,
            "CANCEL",
            null,
            null,
            null,
            Map.of(),
            Map.of()
        );
        RuntimeTurnResult result = runtimeClient.resumeChat(payload);
        return finalizeAssistantMessage(accountId, conv, result);
    }

    /**
     * 会话删除后尽力清理执行面 Checkpointer 中对应的线程快照。
     */
    public void notifyThreadDeleted(String sessionUuid) {
        if (!runtimeProperties.isEnabled() || sessionUuid == null || sessionUuid.isBlank()) {
            return;
        }
        runtimeClient.deleteThreadBestEffort(sessionUuid.trim());
    }

    private PreparedTurn prepareTurn(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        ChatTurnRequest request
    ) {
        InputMode inputMode = request.inputMode() == null ? InputMode.TEXT : request.inputMode();
        String sourceSystem = request.sourceSystemCode() == null || request.sourceSystemCode().isBlank()
            ? "AI"
            : request.sourceSystemCode().trim();
        String userText = request.message().trim();

        ConversationEntity conv = getOrCreateLangGraphConversation(
            accountId,
            request.sessionUuid(),
            sourceSystem,
            userText
        );
        conversationRepository.insertMessage(conv.id(), "USER", inputMode, userText, "{}");

        ResolvedModel primaryModel = modelRoutingService.requireModel(
            ModelType.LLM,
            request.llmModelId(),
            null
        );
        String threadId = resolveThreadId(conv);
        List<RuntimeTemplatePayload> authorizedTemplates = loadAuthorizedTemplates(permissions);
        List<RuntimeKnowledgeBasePayload> authorizedKbs = loadAuthorizedKnowledgeBases(accountId, permissions);
        List<RuntimeVisualWorkflowPayload> authorizedWorkflows = loadAuthorizedVisualWorkflows(
            permissions,
            conv.activeWorkflowId(),
            conv.activeWorkflowVersion()
        );
        RuntimeModelPayload embeddingModel = modelRoutingService.findModel(ModelType.EMBEDDING, null, null)
            .map(RuntimeModelPayload::from)
            .orElse(null);
        RuntimeModelPayload rerankModel = modelRoutingService.findModel(ModelType.RERANK, null, null)
            .map(RuntimeModelPayload::from)
            .orElse(null);

        RuntimeChatPayload payload = new RuntimeChatPayload(
            conv.sessionUuid(),
            threadId,
            conv.id(),
            accountId,
            sourceSystem,
            userText,
            inputMode.name(),
            permissions == null ? List.of() : permissions.stream().sorted().toList(),
            Map.of(),
            Boolean.TRUE.equals(request.voiceReply()),
            bearerToken == null ? "" : bearerToken,
            RuntimeModelPayload.from(primaryModel),
            null,
            authorizedTemplates,
            authorizedKbs,
            authorizedWorkflows,
            embeddingModel,
            rerankModel
        );
        return new PreparedTurn(conv, threadId, primaryModel, payload);
    }

    private RuntimeResumePayload buildResumePayload(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        ConversationEntity conv,
        String action,
        String message,
        String slotKey,
        String vaultTicket,
        Map<String, Object> values,
        Map<String, String> sensitiveTickets
    ) {
        ResolvedModel primaryModel = modelRoutingService.requireModel(ModelType.LLM, null, null);
        RuntimeModelPayload embeddingModel = modelRoutingService.findModel(ModelType.EMBEDDING, null, null)
            .map(RuntimeModelPayload::from)
            .orElse(null);
        RuntimeModelPayload rerankModel = modelRoutingService.findModel(ModelType.RERANK, null, null)
            .map(RuntimeModelPayload::from)
            .orElse(null);
        return new RuntimeResumePayload(
            conv.sessionUuid(),
            resolveThreadId(conv),
            conv.id(),
            accountId,
            conv.sourceSystemCode(),
            action,
            message,
            slotKey,
            vaultTicket,
            values,
            sensitiveTickets,
            permissions == null ? List.of() : permissions.stream().sorted().toList(),
            false,
            bearerToken == null ? "" : bearerToken,
            RuntimeModelPayload.from(primaryModel),
            null,
            loadAuthorizedTemplates(permissions),
            loadAuthorizedKnowledgeBases(accountId, permissions),
            loadAuthorizedVisualWorkflows(permissions, conv.activeWorkflowId(), conv.activeWorkflowVersion()),
            embeddingModel,
            rerankModel
        );
    }

    private List<RuntimeTemplatePayload> loadAuthorizedTemplates(Set<String> permissions) {
        if (templateCatalogAssembler == null) {
            return List.of();
        }
        return templateCatalogAssembler.loadAuthorizedTemplates(permissions);
    }

    private List<RuntimeKnowledgeBasePayload> loadAuthorizedKnowledgeBases(
        long accountId,
        Set<String> permissions
    ) {
        if (knowledgeBaseRepository == null) {
            return List.of();
        }
        return knowledgeBaseRepository.findAuthorizedEnabled(accountId, permissions).stream()
            .map(kb -> new RuntimeKnowledgeBasePayload(kb.id(), kb.kbCode(), kb.name(), kb.description()))
            .toList();
    }

    private List<RuntimeVisualWorkflowPayload> loadAuthorizedVisualWorkflows(
        Set<String> permissions,
        Long lockedWorkflowId,
        Integer lockedWorkflowVersion
    ) {
        if (visualWorkflowAppService == null) {
            return List.of();
        }
        return visualWorkflowAppService.loadAuthorizedPublishedCatalog(
            permissions,
            lockedWorkflowId,
            lockedWorkflowVersion
        );
    }

    private void handleStreamEvent(
        RuntimeStreamEvent event,
        StringBuilder deltaAccumulator,
        AtomicReference<RuntimeTurnResult> doneRef,
        AtomicBoolean errored,
        StreamSink sink
    ) {
        String eventName = event.event() == null ? "message" : event.event();
        String dataJson = event.dataJson() == null ? "{}" : event.dataJson();
        try {
            switch (eventName) {
                case "status" -> sink.onStatus(parseMap(dataJson));
                case "node_event" -> sink.onNodeEvent(parseMap(dataJson));
                case "interrupt" -> sink.onInterrupt(parseMap(dataJson));
                case "citation" -> {
                    List<KnowledgeCitation> citations = objectMapper.readValue(
                        dataJson,
                        new TypeReference<List<KnowledgeCitation>>() {}
                    );
                    if (citations != null && !citations.isEmpty()) {
                        sink.onCitations(citations);
                    }
                }
                case "delta" -> {
                    JsonNode node = objectMapper.readTree(dataJson);
                    String text = node.path("text").asString("");
                    if (!text.isEmpty()) {
                        deltaAccumulator.append(text);
                        sink.onDelta(text);
                    }
                }
                case "done" -> {
                    RuntimeTurnResult result = objectMapper.readValue(dataJson, RuntimeTurnResult.class);
                    doneRef.set(result);
                }
                case "error" -> {
                    errored.set(true);
                    JsonNode node = objectMapper.readTree(dataJson);
                    String code = node.path("code").asString("AI_RUNTIME_500");
                    String msg = node.path("message").asString("AI 执行引擎处理失败");
                    String traceId = node.path("traceId").asString(TraceIds.current());
                    sink.onError(code, msg, traceId);
                }
                default -> LOG.debug("Ignoring unknown runtime SSE event type={}", eventName);
            }
        } catch (Exception ex) {
            LOG.warn("Failed to parse runtime SSE event={}, payload={}", eventName, dataJson, ex);
        }
    }

    private ChatTurnResponse finalizeAssistantMessage(
        long accountId,
        ConversationEntity conv,
        RuntimeTurnResult result
    ) {
        String replyText = result.replyText() == null ? "" : result.replyText();
        WorkflowStateView view = result.workflow() != null
            ? result.workflow()
            : idleWorkflowView();

        WorkflowStatus persistedStatus = result.isInterrupted() && view.status() != null
            ? view.status()
            : WorkflowStatus.IDLE;
        Long persistedTemplateId = result.isInterrupted() ? result.activeTemplateId() : null;
        Long persistedWorkflowId = result.isInterrupted() ? result.activeWorkflowId() : null;
        Integer persistedWorkflowVersion = result.isInterrupted() ? result.activeWorkflowVersion() : null;
        OffsetDateTime expiresAt = result.isInterrupted()
            ? OffsetDateTime.now().plusMinutes(WORKFLOW_TTL_MINUTES)
            : null;

        // 流程不再挂起时兜底焚毁该会话的全部敏感票据。
        if (!result.isInterrupted() && sensitiveVault != null) {
            sensitiveVault.clearSession(accountId, conv.sessionUuid());
        }

        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("engine", ConversationEntity.ENGINE_LANGGRAPH);
        metadata.put("route", result.route() == null ? "direct_chat" : result.route());
        metadata.put("llmModelUsed", result.llmModelUsed() == null ? "" : result.llmModelUsed());
        if (!result.safeNodeTraces().isEmpty()) {
            metadata.put("nodeTraces", result.safeNodeTraces());
        }
        if (result.routerMeta() != null && !result.routerMeta().isEmpty()) {
            metadata.put("routerMeta", result.routerMeta());
        }
        if (!result.safeStepResults().isEmpty()) {
            metadata.put("stepResults", result.safeStepResults());
        }
        if (!result.safeCitations().isEmpty()) {
            metadata.put("citations", result.safeCitations());
        }
        if (result.auditId() != null) {
            metadata.put("auditId", result.auditId());
        }
        if (result.executionSuccess() != null) {
            metadata.put("executionSuccess", result.executionSuccess());
        }
        if (result.executionHttpStatus() != null) {
            metadata.put("executionHttpStatus", result.executionHttpStatus());
        }
        String metadataJson = objectMapper.writeValueAsString(metadata);

        conversationRepository.insertMessage(
            conv.id(),
            "ASSISTANT",
            InputMode.TEXT,
            replyText,
            metadataJson
        );
        conversationRepository.updateWorkflowState(
            conv.id(),
            conv.title(),
            persistedStatus,
            persistedTemplateId,
            "{}",
            expiresAt
        );
        if (persistedWorkflowId != null || conv.activeWorkflowId() != null) {
            conversationRepository.updateEngineBinding(
                conv.id(),
                ConversationEntity.ENGINE_LANGGRAPH,
                resolveThreadId(conv),
                persistedWorkflowId,
                persistedWorkflowVersion
            );
        }
        if (workflowRunAppService != null
            && ("visual_workflow_dispatch".equals(result.route())
                || !result.safeWorkflowNodeTraces().isEmpty())) {
            int totalNodeMs = result.safeWorkflowNodeTraces().stream()
                .mapToInt(t -> Math.max(0, t.latencyMs()))
                .sum();
            Long wfId = result.activeWorkflowId() != null ? result.activeWorkflowId() : conv.activeWorkflowId();
            int wfVer = result.activeWorkflowVersion() != null
                ? result.activeWorkflowVersion()
                : (conv.activeWorkflowVersion() == null ? 0 : conv.activeWorkflowVersion());
            String wfCode = view.templateCode();
            workflowRunAppService.recordChatWorkflowRunBestEffort(
                wfId,
                wfCode,
                wfVer,
                accountId,
                conv.id(),
                replyText,
                result.isInterrupted(),
                result.executionSuccess(),
                totalNodeMs,
                result.safeWorkflowNodeTraces()
            );
        }

        return new ChatTurnResponse(
            conv.sessionUuid(),
            replyText,
            view,
            result.isExecuted(),
            result.executionSuccess(),
            result.executionHttpStatus(),
            result.extractedData(),
            result.auditId(),
            result.llmModelUsed(),
            result.safeStepResults(),
            result.safeCitations()
        );
    }

    private ConversationEntity requireLangGraphConversation(long accountId, String sessionUuid) {
        return conversationRepository.findByUuidAndAccount(sessionUuid.trim(), accountId)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_301", "会话不存在"));
    }

    private ConversationEntity getOrCreateLangGraphConversation(
        long accountId,
        String sessionUuid,
        String sourceSystem,
        String firstUserMessage
    ) {
        if (sessionUuid != null && !sessionUuid.isBlank()) {
            ConversationEntity existing = conversationRepository
                .findByUuidAndAccount(sessionUuid.trim(), accountId)
                .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_301", "会话不存在"));
            if (!existing.isLangGraphEngine()) {
                return conversationRepository.updateEngineBinding(
                    existing.id(),
                    ConversationEntity.ENGINE_LANGGRAPH,
                    resolveThreadId(existing),
                    null,
                    null
                );
            }
            return existing;
        }
        String newUuid = UUID.randomUUID().toString();
        String title = firstUserMessage.length() <= 32
            ? firstUserMessage
            : firstUserMessage.substring(0, 32) + "...";
        return conversationRepository.insertConversation(new ConversationEntity(
            0L,
            newUuid,
            accountId,
            sourceSystem,
            title,
            WorkflowStatus.IDLE,
            null,
            "{}",
            null,
            null,
            null,
            ConversationEntity.ENGINE_LANGGRAPH,
            newUuid,
            null,
            null
        ));
    }

    private static String resolveThreadId(ConversationEntity conv) {
        return conv.threadId() == null || conv.threadId().isBlank()
            ? conv.sessionUuid()
            : conv.threadId();
    }

    private static WorkflowStateView idleWorkflowView() {
        return new WorkflowStateView(
            WorkflowStatus.IDLE,
            null,
            null,
            null,
            null,
            false,
            List.of(),
            List.of(),
            null
        );
    }

    private static String formatMaskedWidgetAuditSummary(
        Map<String, Object> values,
        Map<String, String> sensitiveTickets
    ) {
        StringBuilder sb = new StringBuilder("已通过交互小组件提交参数：");
        boolean first = true;
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            if (!first) {
                sb.append("，");
            }
            sb.append(entry.getKey()).append("=").append(entry.getValue());
            first = false;
        }
        for (String sensitiveKey : sensitiveTickets.keySet()) {
            if (!first) {
                sb.append("，");
            }
            sb.append(sensitiveKey).append("=******");
            first = false;
        }
        return first ? "已提交交互小组件参数" : sb.toString();
    }

    private Map<String, Object> parseMap(String json) {
        Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
        return parsed == null ? Map.of() : parsed;
    }

    private static boolean isIdleStatus(WorkflowStatus status) {
        return status == null
            || status == WorkflowStatus.IDLE
            || status == WorkflowStatus.COMPLETED
            || status == WorkflowStatus.CANCELLED;
    }

    private record PreparedTurn(
        ConversationEntity conversation,
        String threadId,
        ResolvedModel primaryModel,
        RuntimeChatPayload payload
    ) {}

    /**
     * 真流式对话输出接收器，解耦门面服务与 Servlet {@code SseEmitter}。
     */
    public interface StreamSink {

        void onStatus(Map<String, Object> statusPayload);

        void onNodeEvent(Map<String, Object> nodePayload);

        default void onInterrupt(Map<String, Object> interruptPayload) {
            // Optional hook for streaming interrupt notifications.
        }

        default void onCitations(List<KnowledgeCitation> citations) {
            // Optional hook for streaming RAG citations.
        }

        void onDelta(String text);

        void onDone(ChatTurnResponse response);

        void onError(String code, String message, String traceId);
    }
}
