package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.ErrorRecoveryRule;
import baosys.ai.api.module.payloads.InputMode;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.payloads.WorkflowStatus;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.api.module.responses.ChatMessageResponse;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.api.module.responses.ConversationDetailResponse;
import baosys.ai.api.module.responses.ConversationSummaryResponse;
import baosys.ai.api.module.responses.LookupCandidate;
import baosys.ai.api.module.responses.PendingConfirmation;
import baosys.ai.api.module.responses.WorkflowActiveWidget;
import baosys.ai.api.module.responses.WorkflowSlotState;
import baosys.ai.api.module.responses.WorkflowStateView;
import baosys.ai.api.module.responses.WorkflowStepExecutionView;
import baosys.ai.api.module.responses.WorkflowWidgetField;
import baosys.ai.infra.model.LlmChatClient;
import baosys.ai.infra.model.LlmChatMessage;
import baosys.ai.infra.model.LlmChatRequest;
import baosys.ai.infra.model.LlmChatResult;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.OpenAiCompatibleLlmChatClient;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.ChatMessageEntity;
import baosys.ai.infra.persistence.ConversationEntity;
import baosys.ai.infra.persistence.ConversationRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.RenderedHttpRequest;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.ai.infra.template.WorkflowStepExecutor;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.ai.infra.workflow.WidgetOptionLoader;
import baosys.ai.infra.workflow.WorkflowPromptBuilder;
import baosys.ai.infra.workflow.WorkflowRuntimeState;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 多轮槽位引导工作流与对话核心编排服务。
 */
@Service
public class ChatWorkflowAppService {

    private static final Logger LOG = LoggerFactory.getLogger(ChatWorkflowAppService.class);
    private static final long WORKFLOW_TTL_MINUTES = 10L;
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    private static final Pattern CHOICE_INDEX_PATTERN = Pattern.compile("(\\d+)");
    private static final Set<String> CANCEL_KEYWORDS = Set.of(
        "取消", "算了", "不用了", "不创建了", "不执行了", "退出", "放弃", "cancel", "abort", "stop"
    );
    private static final Set<String> CONFIRM_KEYWORDS = Set.of(
        "确认", "确定", "是的", "好的", "好", "执行", "同意", "创建吧", "确认执行", "yes", "ok", "confirm"
    );

    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ErrorRecoveryRule>> RECOVERY_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<WorkflowStepPayload>> STEP_LIST_TYPE = new TypeReference<>() {};

    private final ConversationRepository conversationRepository;
    private final ApiTemplateRepository templateRepository;
    private final TargetServiceRepository targetServiceRepository;
    private final ModelRoutingService modelRoutingService;
    private final LlmChatClient llmChatClient;
    private final SafeTemplateRenderer renderer;
    private final TargetApiExecutor executor;
    private final SensitiveSlotVault sensitiveVault;
    private final WidgetOptionLoader widgetOptionLoader;
    private final WorkflowStepExecutor stepExecutor;
    private final ObjectMapper objectMapper;

    public ChatWorkflowAppService(
        ConversationRepository conversationRepository,
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        ModelRoutingService modelRoutingService,
        LlmChatClient llmChatClient,
        SafeTemplateRenderer renderer,
        TargetApiExecutor executor,
        SensitiveSlotVault sensitiveVault,
        ObjectMapper objectMapper
    ) {
        this(
            conversationRepository,
            templateRepository,
            targetServiceRepository,
            modelRoutingService,
            llmChatClient,
            renderer,
            executor,
            sensitiveVault,
            new WidgetOptionLoader(targetServiceRepository, executor, objectMapper),
            new WorkflowStepExecutor(targetServiceRepository, renderer, executor, objectMapper),
            objectMapper
        );
    }

    @Autowired
    public ChatWorkflowAppService(
        ConversationRepository conversationRepository,
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        ModelRoutingService modelRoutingService,
        LlmChatClient llmChatClient,
        SafeTemplateRenderer renderer,
        TargetApiExecutor executor,
        SensitiveSlotVault sensitiveVault,
        WidgetOptionLoader widgetOptionLoader,
        WorkflowStepExecutor stepExecutor,
        ObjectMapper objectMapper
    ) {
        this.conversationRepository = conversationRepository;
        this.templateRepository = templateRepository;
        this.targetServiceRepository = targetServiceRepository;
        this.modelRoutingService = modelRoutingService;
        this.llmChatClient = llmChatClient;
        this.renderer = renderer;
        this.executor = executor;
        this.sensitiveVault = sensitiveVault;
        this.widgetOptionLoader = widgetOptionLoader;
        this.stepExecutor = stepExecutor;
        this.objectMapper = objectMapper;
    }

    public List<ConversationSummaryResponse> listSessions(long accountId, int limit) {
        return conversationRepository.findByAccount(accountId, limit).stream()
            .map(c -> new ConversationSummaryResponse(
                c.sessionUuid(),
                c.sourceSystemCode(),
                c.title(),
                c.workflowStatus(),
                c.createdAt(),
                c.updatedAt()
            ))
            .toList();
    }

    public ConversationDetailResponse getSession(long accountId, String sessionUuid) {
        return getSession(accountId, null, sessionUuid);
    }

    public ConversationDetailResponse getSession(long accountId, String bearerToken, String sessionUuid) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        WorkflowRuntimeState state = parseState(conv.workflowStateJson());
        WorkflowStateView view = buildWorkflowView(accountId, bearerToken, conv, state);
        List<ChatMessageResponse> messages = conversationRepository.findMessages(conv.id(), 100)
            .stream()
            .map(this::toMessageResponse)
            .toList();
        return new ConversationDetailResponse(
            conv.sessionUuid(),
            conv.sourceSystemCode(),
            conv.title(),
            view,
            messages
        );
    }

    public void deleteSession(long accountId, String sessionUuid) {
        sensitiveVault.clearSession(accountId, sessionUuid);
        int deleted = conversationRepository.deleteByUuidAndAccount(sessionUuid, accountId);
        if (deleted == 0) {
            throw new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_301", "会话不存在");
        }
    }

    /**
     * 处理一轮自然语言对话（文本或语音转写结果）。
     */
    public ChatTurnResponse handleTurn(
        long accountId,
        String bearerToken,
        Set<String> userPermissions,
        ChatTurnRequest request
    ) {
        InputMode inputMode = request.inputMode() == null ? InputMode.TEXT : request.inputMode();
        String sourceSystem = request.sourceSystemCode() == null || request.sourceSystemCode().isBlank()
            ? "AI"
            : request.sourceSystemCode().trim();
        String userText = request.message().trim();

        ConversationEntity conv = getOrCreateConversation(accountId, request.sessionUuid(), sourceSystem, userText);
        conv = resetIfExpired(accountId, conv);
        WorkflowRuntimeState state = parseState(conv.workflowStateJson());

        // 若当前聚焦的是敏感槽位但用户仍在对话框直接发送文本，不记录明文到消息历史！
        boolean maskingUserMessage = isCurrentSlotSensitive(conv, state)
            && !isCancelText(userText);
        String storedUserText = maskingUserMessage ? "******（已通过脱敏方式录入敏感参数）" : userText;
        conversationRepository.insertMessage(conv.id(), "USER", inputMode, storedUserText, "{}");

        // 活跃工作流中的全局取消快速响应。
        if (conv.workflowStatus() != WorkflowStatus.IDLE && isCancelText(userText)) {
            return performCancel(accountId, conv, null);
        }

        return switch (conv.workflowStatus()) {
            case IDLE, COMPLETED, CANCELLED -> handleIdleTurn(
                accountId,
                bearerToken,
                userPermissions,
                conv,
                userText,
                request.llmModelId()
            );
            case LOOKUP_DISAMBIGUATING -> handleLookupSelectionTurn(
                accountId,
                bearerToken,
                conv,
                state,
                userText,
                request.llmModelId()
            );
            case SLOT_COLLECTING -> handleSlotCollectingTurn(
                accountId,
                bearerToken,
                conv,
                state,
                userText,
                request.llmModelId()
            );
            case WAITING_CONFIRM -> handleWaitingConfirmTurn(
                accountId,
                bearerToken,
                conv,
                state,
                userText,
                request.llmModelId()
            );
            case EXECUTING -> {
                String busy = "当前操作正在执行中，请稍候。";
                yield saveAssistantTurn(accountId, conv, state, busy, false, null, null, null, null, null);
            }
        };
    }

    /**
     * 安全提交密码等敏感槽位参数（完全绕过 LLM，不落库、不进日志）。
     */
    public ChatTurnResponse submitSecureSlot(
        long accountId,
        String bearerToken,
        String sessionUuid,
        SubmitSecureSlotRequest request
    ) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        conv = resetIfExpired(accountId, conv);
        if (conv.workflowStatus() != WorkflowStatus.SLOT_COLLECTING
            && conv.workflowStatus() != WorkflowStatus.WAITING_CONFIRM) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_301",
                "当前会话没有处于待录入参数的工作流中"
            );
        }
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        ApiTemplateSlotEntity targetSlot = slots.stream()
            .filter(s -> s.slotKey().equals(request.slotKey()))
            .findFirst()
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_302",
                "当前模板不存在槽位: " + request.slotKey()
            ));

        WorkflowRuntimeState state = parseState(conv.workflowStateJson());
        conversationRepository.insertMessage(
            conv.id(),
            "USER",
            InputMode.TEXT,
            "已安全录入「" + targetSlot.label() + "」：******",
            "{}"
        );

        String validationError = validateSingleSlotValue(targetSlot, request.value());
        if (validationError != null) {
            state.setCurrentSlotKey(targetSlot.slotKey());
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            return saveAssistantTurn(accountId, conv, state, validationError, false, null, null, null, null, null);
        }

        if (targetSlot.sensitive()) {
            sensitiveVault.put(accountId, conv.sessionUuid(), targetSlot.slotKey(), request.value());
            state.getSensitiveFilledKeys().add(targetSlot.slotKey());
        } else {
            state.getCollectedSlots().put(targetSlot.slotKey(), request.value());
        }
        return advanceWorkflow(accountId, bearerToken, conv, template, slots, state, null, null);
    }

    /**
     * 统一结构化小组件提交入口（支持单槽位组件与微表单批量提交，敏感字段直入 AES-GCM 保险箱）。
     */
    public ChatTurnResponse submitWidgetInput(
        long accountId,
        String bearerToken,
        String sessionUuid,
        SubmitWidgetInputRequest request
    ) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        conv = resetIfExpired(accountId, conv);
        if (conv.workflowStatus() != WorkflowStatus.SLOT_COLLECTING
            && conv.workflowStatus() != WorkflowStatus.WAITING_CONFIRM) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_301",
                "当前会话没有处于待录入参数的工作流中"
            );
        }
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        Map<String, ApiTemplateSlotEntity> slotMap = new LinkedHashMap<>();
        for (ApiTemplateSlotEntity s : slots) {
            slotMap.put(s.slotKey(), s);
        }

        Map<String, Object> normalValues = request.values() == null ? Map.of() : request.values();
        Map<String, String> secretValues = request.sensitiveValues() == null
            ? Map.of()
            : request.sensitiveValues();
        if (normalValues.isEmpty() && secretValues.isEmpty()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_305", "请至少填写一项参数后再提交");
        }

        WorkflowRuntimeState state = parseState(conv.workflowStateJson());
        List<String> summaryParts = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        String firstErrorSlot = null;

        for (Map.Entry<String, Object> entry : normalValues.entrySet()) {
            ApiTemplateSlotEntity target = slotMap.get(entry.getKey());
            if (target == null) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_302",
                    "当前模板不存在槽位: " + entry.getKey()
                );
            }
            Object rawVal = entry.getValue();
            if (isBlankSlotInput(rawVal)) {
                if (target.required() && !isSlotFilled(accountId, conv.sessionUuid(), target, state)) {
                    if (firstErrorSlot == null) {
                        firstErrorSlot = target.slotKey();
                    }
                    errors.add("「" + target.label() + "」为必填项");
                }
                continue;
            }
            String err = validateSingleSlotValue(target, rawVal);
            if (err != null) {
                if (firstErrorSlot == null) {
                    firstErrorSlot = target.slotKey();
                }
                errors.add(err);
                continue;
            }
            if (target.sensitive()) {
                sensitiveVault.put(accountId, conv.sessionUuid(), target.slotKey(), String.valueOf(rawVal));
                state.getSensitiveFilledKeys().add(target.slotKey());
                summaryParts.add(target.label() + "=******");
            } else {
                state.getCollectedSlots().put(target.slotKey(), rawVal);
                summaryParts.add(target.label() + "=" + formatSummaryValue(rawVal));
            }
        }

        for (Map.Entry<String, String> entry : secretValues.entrySet()) {
            ApiTemplateSlotEntity target = slotMap.get(entry.getKey());
            if (target == null) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_302",
                    "当前模板不存在槽位: " + entry.getKey()
                );
            }
            String rawSecret = entry.getValue();
            if (rawSecret == null || rawSecret.isBlank()) {
                if (target.required() && !isSlotFilled(accountId, conv.sessionUuid(), target, state)) {
                    if (firstErrorSlot == null) {
                        firstErrorSlot = target.slotKey();
                    }
                    errors.add("「" + target.label() + "」为必填项");
                }
                continue;
            }
            String err = validateSingleSlotValue(target, rawSecret);
            if (err != null) {
                if (firstErrorSlot == null) {
                    firstErrorSlot = target.slotKey();
                }
                errors.add(err);
                continue;
            }
            sensitiveVault.put(accountId, conv.sessionUuid(), target.slotKey(), rawSecret);
            state.getSensitiveFilledKeys().add(target.slotKey());
            summaryParts.add(target.label() + "=******");
        }

        String userSummary = summaryParts.isEmpty()
            ? "已通过交互小组件提交参数"
            : "已通过交互小组件录入：" + String.join("，", summaryParts);
        conversationRepository.insertMessage(conv.id(), "USER", InputMode.TEXT, userSummary, "{}");

        if (!errors.isEmpty()) {
            if (firstErrorSlot != null) {
                state.setCurrentSlotKey(firstErrorSlot);
            }
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            return saveAssistantTurn(
                accountId,
                bearerToken,
                conv,
                state,
                String.join("；", errors),
                false,
                null,
                null,
                null,
                null,
                null,
                List.of()
            );
        }

        return advanceWorkflow(accountId, bearerToken, conv, template, slots, state, null, null);
    }

    /**
     * 在确认或收集阶段重新打开指定槽位的辅助小组件进行修改。
     */
    public ChatTurnResponse reopenSlotForEdit(
        long accountId,
        String bearerToken,
        String sessionUuid,
        String slotKey
    ) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        conv = resetIfExpired(accountId, conv);
        if (conv.workflowStatus() != WorkflowStatus.WAITING_CONFIRM
            && conv.workflowStatus() != WorkflowStatus.SLOT_COLLECTING) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_301",
                "当前会话没有处于可修改参数的工作流中"
            );
        }
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        ApiTemplateSlotEntity target = findSlot(slots, slotKey);
        if (target == null) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_302",
                "当前模板不存在槽位: " + slotKey
            );
        }

        WorkflowRuntimeState state = parseState(conv.workflowStateJson());
        state.setCurrentSlotKey(target.slotKey());
        state.setPendingConfirmPrompt(null);
        state.setLookupCandidates(List.of());
        conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);

        String prompt = "请在下方小组件中修改「" + target.label() + "」：";
        return saveAssistantTurn(
            accountId,
            bearerToken,
            conv,
            state,
            prompt,
            false,
            null,
            null,
            null,
            null,
            null,
            List.of()
        );
    }

    /**
     * 确认执行处于 {@code WAITING_CONFIRM} 状态的模板。
     */
    public ChatTurnResponse confirmExecution(long accountId, String bearerToken, String sessionUuid) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        conv = resetIfExpired(accountId, conv);
        if (conv.workflowStatus() != WorkflowStatus.WAITING_CONFIRM) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_303",
                "当前会话没有待确认执行的操作"
            );
        }
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        WorkflowRuntimeState state = parseState(conv.workflowStateJson());
        conversationRepository.insertMessage(conv.id(), "USER", InputMode.TEXT, "确认执行", "{}");
        return executeTemplateAndReply(accountId, bearerToken, conv, template, slots, state, null);
    }

    /**
     * 主动取消当前工作流并立即清理全部敏感槽位缓存。
     */
    public ChatTurnResponse cancelWorkflow(long accountId, String sessionUuid) {
        ConversationEntity conv = requireConversation(accountId, sessionUuid);
        return performCancel(accountId, conv, null);
    }

    private ChatTurnResponse handleIdleTurn(
        long accountId,
        String bearerToken,
        Set<String> userPermissions,
        ConversationEntity conv,
        String userText,
        Long preferredModelId
    ) {
        List<ApiTemplateEntity> permittedTemplates = loadPermittedTemplates(
            userPermissions,
            conv.sourceSystemCode()
        );
        Map<Long, List<ApiTemplateSlotEntity>> slotsMap = new HashMap<>();
        for (ApiTemplateEntity tpl : permittedTemplates) {
            slotsMap.put(tpl.id(), templateRepository.findSlotsByTemplateId(tpl.id()));
        }

        ResolvedModel llm = modelRoutingService.requireModel(ModelType.LLM, preferredModelId, null);
        List<LlmChatMessage> history = loadRecentHistory(conv.id());
        List<LlmChatMessage> prompt = WorkflowPromptBuilder.buildIntentMatchingMessages(
            objectMapper,
            permittedTemplates,
            slotsMap,
            conv.sourceSystemCode(),
            history,
            userText
        );

        LlmChatResult llmResult = llmChatClient.complete(llm, new LlmChatRequest(prompt, true, 0.1, 800));
        JsonNode decision = parseJsonObjectSafe(llmResult.content());
        String action = decision.path("action").asString("FREE_CHAT");

        if (!"MATCH_TEMPLATE".equalsIgnoreCase(action)) {
            String reply = decision.path("reply").asString("");
            if (reply.isBlank()) {
                reply = buildCapabilitiesHelp(permittedTemplates);
            }
            return saveAssistantTurn(
                accountId,
                conv,
                WorkflowRuntimeState.empty(),
                reply,
                false,
                null,
                null,
                null,
                null,
                llmResult.modelUsed()
            );
        }

        String matchedCode = decision.path("templateCode").asString("");
        ApiTemplateEntity template = permittedTemplates.stream()
            .filter(t -> t.templateCode().equalsIgnoreCase(matchedCode))
            .findFirst()
            .orElse(null);
        if (template == null) {
            String fallback = "我理解您想执行业务操作，但当前账号暂无可用匹配模板。"
                + buildCapabilitiesHelp(permittedTemplates);
            return saveAssistantTurn(
                accountId,
                conv,
                WorkflowRuntimeState.empty(),
                fallback,
                false,
                null,
                null,
                null,
                null,
                llmResult.modelUsed()
            );
        }

        List<ApiTemplateSlotEntity> slots = slotsMap.getOrDefault(template.id(), List.of());
        WorkflowRuntimeState state = WorkflowRuntimeState.empty();
        String lookupKeyword = readNullableText(decision.path("lookupKeyword"));

        List<String> slotErrors = applyExtractedSlots(
            accountId,
            conv.sessionUuid(),
            slots,
            state,
            decision.path("extractedSlots")
        );
        if (!slotErrors.isEmpty()) {
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            return saveAssistantTurn(
                accountId,
                conv,
                state,
                String.join("；", slotErrors),
                false,
                null,
                null,
                null,
                null,
                llmResult.modelUsed()
            );
        }

        return advanceWorkflow(
            accountId,
            bearerToken,
            conv,
            template,
            slots,
            state,
            lookupKeyword,
            llmResult.modelUsed()
        );
    }

    private ChatTurnResponse handleSlotCollectingTurn(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        WorkflowRuntimeState state,
        String userText,
        Long preferredModelId
    ) {
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        ApiTemplateSlotEntity currentSlot = findSlot(slots, state.getCurrentSlotKey());

        // 若当前槽位是敏感字段（如密码），绝不将明文发给外部大模型，直接在本地安全校验并入保险箱！
        if (currentSlot != null && currentSlot.sensitive()) {
            String error = validateSingleSlotValue(currentSlot, userText);
            if (error != null) {
                return saveAssistantTurn(accountId, conv, state, error, false, null, null, null, null, null);
            }
            sensitiveVault.put(accountId, conv.sessionUuid(), currentSlot.slotKey(), userText);
            state.getSensitiveFilledKeys().add(currentSlot.slotKey());
            return advanceWorkflow(accountId, bearerToken, conv, template, slots, state, null, null);
        }

        ResolvedModel llm = modelRoutingService.requireModel(
            ModelType.LLM,
            preferredModelId,
            template.llmModelId()
        );
        List<LlmChatMessage> prompt = WorkflowPromptBuilder.buildSlotExtractionMessages(
            objectMapper,
            template,
            slots,
            state,
            false,
            userText
        );
        LlmChatResult llmResult = llmChatClient.complete(llm, new LlmChatRequest(prompt, true, 0.1, 600));
        JsonNode parsed = parseJsonObjectSafe(llmResult.content());
        String intent = parsed.path("intent").asString("PROVIDE_SLOTS");

        if ("CANCEL".equalsIgnoreCase(intent)) {
            return performCancel(accountId, conv, llmResult.modelUsed());
        }
        if ("SKIP_OPTIONAL".equalsIgnoreCase(intent) && currentSlot != null && !currentSlot.required()) {
            Object defVal = parseAnyJson(currentSlot.defaultValueJson());
            if (defVal != null) {
                state.getCollectedSlots().put(currentSlot.slotKey(), defVal);
            }
            return advanceWorkflow(
                accountId,
                bearerToken,
                conv,
                template,
                slots,
                state,
                null,
                llmResult.modelUsed()
            );
        }

        String lookupKeyword = readNullableText(parsed.path("lookupKeyword"));
        JsonNode extracted = parsed.path("slots");
        List<String> errors = applyExtractedSlots(accountId, conv.sessionUuid(), slots, state, extracted);

        // 若模型未提取出任何字段且也没有联动词，但当前正好在追问某个非联动槽位，将用户原文直接尝试填入当前槽位兜底。
        if (errors.isEmpty()
            && (extracted == null || !extracted.isObject() || extracted.isEmpty())
            && lookupKeyword == null
            && currentSlot != null) {
            if (currentSlot.lookupConfigJson() != null) {
                lookupKeyword = userText;
            } else {
                String err = validateSingleSlotValue(currentSlot, userText);
                if (err != null) {
                    return saveAssistantTurn(
                        accountId,
                        conv,
                        state,
                        err,
                        false,
                        null,
                        null,
                        null,
                        null,
                        llmResult.modelUsed()
                    );
                }
                state.getCollectedSlots().put(currentSlot.slotKey(), userText);
            }
        }

        if (!errors.isEmpty()) {
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            return saveAssistantTurn(
                accountId,
                conv,
                state,
                String.join("；", errors),
                false,
                null,
                null,
                null,
                null,
                llmResult.modelUsed()
            );
        }

        return advanceWorkflow(
            accountId,
            bearerToken,
            conv,
            template,
            slots,
            state,
            lookupKeyword,
            llmResult.modelUsed()
        );
    }

    private ChatTurnResponse handleLookupSelectionTurn(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        WorkflowRuntimeState state,
        String userText,
        Long preferredModelId
    ) {
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        List<LookupCandidate> candidates = state.getLookupCandidates();

        LookupCandidate chosen = matchCandidate(candidates, userText);
        if (chosen == null) {
            String retry = "未识别到您选择的候选项，请回复编号（1~" + candidates.size() + "）或点击上方候选项，也可以说「取消」。";
            return saveAssistantTurn(accountId, conv, state, retry, false, null, null, null, null, null);
        }

        if (chosen.resolvedSlots() != null && !chosen.resolvedSlots().isEmpty()) {
            state.getCollectedSlots().putAll(chosen.resolvedSlots());
        } else if (state.getCurrentSlotKey() != null) {
            state.getCollectedSlots().put(state.getCurrentSlotKey(), chosen.value());
        }
        state.setLookupCandidates(List.of());
        return advanceWorkflow(accountId, bearerToken, conv, template, slots, state, null, null);
    }

    private ChatTurnResponse handleWaitingConfirmTurn(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        WorkflowRuntimeState state,
        String userText,
        Long preferredModelId
    ) {
        ApiTemplateEntity template = requireActiveTemplate(conv);
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());

        if (isConfirmText(userText)) {
            return executeTemplateAndReply(accountId, bearerToken, conv, template, slots, state, null);
        }

        ResolvedModel llm = modelRoutingService.requireModel(
            ModelType.LLM,
            preferredModelId,
            template.llmModelId()
        );
        List<LlmChatMessage> prompt = WorkflowPromptBuilder.buildSlotExtractionMessages(
            objectMapper,
            template,
            slots,
            state,
            true,
            userText
        );
        LlmChatResult llmResult = llmChatClient.complete(llm, new LlmChatRequest(prompt, true, 0.1, 600));
        JsonNode parsed = parseJsonObjectSafe(llmResult.content());
        String intent = parsed.path("intent").asString("UNKNOWN");

        if ("CONFIRM".equalsIgnoreCase(intent)) {
            return executeTemplateAndReply(
                accountId,
                bearerToken,
                conv,
                template,
                slots,
                state,
                llmResult.modelUsed()
            );
        }
        if ("CANCEL".equalsIgnoreCase(intent)) {
            return performCancel(accountId, conv, llmResult.modelUsed());
        }

        JsonNode modified = parsed.path("slots");
        if (modified != null && modified.isObject() && !modified.isEmpty()) {
            List<String> errors = applyExtractedSlots(accountId, conv.sessionUuid(), slots, state, modified);
            if (!errors.isEmpty()) {
                conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
                return saveAssistantTurn(
                    accountId,
                    conv,
                    state,
                    String.join("；", errors),
                    false,
                    null,
                    null,
                    null,
                    null,
                    llmResult.modelUsed()
                );
            }
            return advanceWorkflow(
                accountId,
                bearerToken,
                conv,
                template,
                slots,
                state,
                null,
                llmResult.modelUsed()
            );
        }

        String remind = "当前正在等待您确认是否执行「" + template.name() + "」。请回复「确认」执行，直接说明要修改的参数，或回复「取消」。";
        return saveAssistantTurn(
            accountId,
            conv,
            state,
            remind,
            false,
            null,
            null,
            null,
            null,
            llmResult.modelUsed()
        );
    }

    /**
     * 核心推进器：检查缺失必填槽位 -> 执行前置联动查询 -> 进入引导追问 / 二次确认 / 直接执行。
     */
    private ChatTurnResponse advanceWorkflow(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state,
        String lookupKeyword,
        String modelUsed
    ) {
        String sessionUuid = conv.sessionUuid();
        // 自动应用选填且有默认值的槽位（若未显式提供）。
        for (ApiTemplateSlotEntity slot : slots) {
            if (!slot.required() && !isSlotFilled(accountId, sessionUuid, slot, state)) {
                Object def = parseAnyJson(slot.defaultValueJson());
                if (def != null) {
                    state.getCollectedSlots().put(slot.slotKey(), def);
                }
            }
        }

        List<ApiTemplateSlotEntity> missingRequired = slots.stream()
            .filter(s -> s.required() && !isSlotFilled(accountId, sessionUuid, s, state))
            .toList();

        if (!missingRequired.isEmpty()) {
            ApiTemplateSlotEntity nextSlot = missingRequired.get(0);

            // 若有 lookupKeyword 且下一缺失槽位配置了前置联动查询模板，自动查询并消歧！
            if (lookupKeyword != null && !lookupKeyword.isBlank() && nextSlot.lookupConfigJson() != null) {
                LookupOutcome lookup = tryExecuteLookup(
                    accountId,
                    bearerToken,
                    conv.id(),
                    slots,
                    nextSlot,
                    lookupKeyword
                );
                if (lookup.handled()) {
                    if (lookup.candidates().isEmpty()) {
                        state.setCurrentSlotKey(nextSlot.slotKey());
                        conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
                        return saveAssistantTurn(
                            accountId,
                            bearerToken,
                            conv,
                            state,
                            "未查到与「" + lookupKeyword + "」相关的记录，请换个名称重试或直接提供编号。",
                            false,
                            null,
                            null,
                            null,
                            null,
                            modelUsed,
                            List.of()
                        );
                    }
                    if (lookup.candidates().size() == 1) {
                        LookupCandidate single = lookup.candidates().get(0);
                        state.getCollectedSlots().putAll(single.resolvedSlots());
                        return advanceWorkflow(accountId, bearerToken, conv, template, slots, state, null, modelUsed);
                    }
                    state.setCurrentSlotKey(nextSlot.slotKey());
                    state.setLookupCandidates(lookup.candidates());
                    conv = persistWorkflow(conv, WorkflowStatus.LOOKUP_DISAMBIGUATING, template.id(), state);
                    StringBuilder sb = new StringBuilder("查到以下 ").append(lookup.candidates().size())
                        .append(" 条候选记录，请选择编号：\n");
                    for (LookupCandidate c : lookup.candidates()) {
                        sb.append(c.index()).append(". ").append(c.label()).append("\n");
                    }
                    return saveAssistantTurn(
                        accountId,
                        bearerToken,
                        conv,
                        state,
                        sb.toString().trim(),
                        false,
                        null,
                        null,
                        null,
                        null,
                        modelUsed,
                        List.of()
                    );
                }
            }

            state.setCurrentSlotKey(nextSlot.slotKey());
            state.setLookupCandidates(List.of());
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            String question = buildMissingSlotsPrompt(template, missingRequired);
            return saveAssistantTurn(
                accountId,
                bearerToken,
                conv,
                state,
                question,
                false,
                null,
                null,
                null,
                null,
                modelUsed,
                List.of()
            );
        }

        // 所有必填槽位均已就绪！
        state.setCurrentSlotKey(null);
        state.setLookupCandidates(List.of());
        if (template.confirmRequired()) {
            String confirmText = renderConfirmPrompt(template, slots, state);
            state.setPendingConfirmPrompt(confirmText);
            conv = persistWorkflow(conv, WorkflowStatus.WAITING_CONFIRM, template.id(), state);
            return saveAssistantTurn(
                accountId,
                bearerToken,
                conv,
                state,
                confirmText,
                false,
                null,
                null,
                null,
                null,
                modelUsed,
                List.of()
            );
        }

        return executeTemplateAndReply(accountId, bearerToken, conv, template, slots, state, modelUsed);
    }

    private ChatTurnResponse executeTemplateAndReply(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state,
        String modelUsed
    ) {
        // 合并非敏感槽位与内存保险箱中的敏感槽位。
        Map<String, Object> mergedValues = new LinkedHashMap<>(state.getCollectedSlots());
        mergedValues.putAll(sensitiveVault.getAllForSession(accountId, conv.sessionUuid()));

        // 检查是否有敏感槽位在内存中过期丢失。
        for (ApiTemplateSlotEntity s : slots) {
            if (s.sensitive() && s.required() && !mergedValues.containsKey(s.slotKey())) {
                state.getSensitiveFilledKeys().remove(s.slotKey());
                state.setCurrentSlotKey(s.slotKey());
                conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
                return saveAssistantTurn(
                    accountId,
                    bearerToken,
                    conv,
                    state,
                    "由于安全保护机制，您之前录入的「" + s.label() + "」已过期，请重新安全录入。",
                    false,
                    null,
                    null,
                    null,
                    null,
                    modelUsed,
                    List.of()
                );
            }
        }

        List<SafeTemplateRenderer.SlotSpec> specs = slots.stream().map(this::toSlotSpec).toList();
        List<WorkflowStepPayload> workflowSteps = parseWorkflowSteps(template.workflowStepsJson());
        if (!workflowSteps.isEmpty()) {
            return executeMultiStepAndReply(
                accountId,
                bearerToken,
                conv,
                template,
                specs,
                workflowSteps,
                mergedValues,
                state,
                modelUsed
            );
        }

        TargetServiceEntity targetService = targetServiceRepository.findById(template.targetServiceId())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_109",
                "绑定的目标服务白名单不存在"
            ));
        if (!targetService.enabled()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_108",
                "目标服务白名单已停用: " + targetService.serviceCode()
            );
        }

        RenderedHttpRequest rendered = renderer.render(
            template.httpMethod(),
            targetService.baseUrl(),
            template.pathTemplate(),
            parseStringMap(template.queryTemplateJson()),
            parseStringMap(template.headersTemplateJson()),
            template.bodyTemplate(),
            specs,
            mergedValues
        );

        if (!rendered.isReadyToExecute()) {
            String err = "参数校验未通过：" + rendered.validationErrors();
            conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
            return saveAssistantTurn(
                accountId,
                bearerToken,
                conv,
                state,
                err,
                false,
                null,
                null,
                null,
                null,
                modelUsed,
                List.of()
            );
        }

        TargetApiExecutor.TargetExecutionResult execResult = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                accountId,
                conv.id(),
                template.id(),
                template.templateCode(),
                template.targetSystemCode(),
                template.authMode(),
                bearerToken,
                targetService.timeoutMs(),
                template.responseExtractPath(),
                rendered,
                modelUsed,
                null,
                null
            )
        );

        // 若执行失败，检查是否命中错误自动恢复规则（如 409 重名回退 name 槽位）！
        if (!execResult.success()) {
            ErrorRecoveryRule matchedRule = matchRecoveryRule(
                parseRecoveryRules(template.errorRecoveryRulesJson()),
                execResult
            );
            if (matchedRule != null) {
                String fallbackSlot = matchedRule.targetSlotKey();
                state.getCollectedSlots().remove(fallbackSlot);
                if (state.getSensitiveFilledKeys().remove(fallbackSlot)) {
                    sensitiveVault.clearSlot(accountId, conv.sessionUuid(), fallbackSlot);
                }
                state.setCurrentSlotKey(fallbackSlot);
                state.setPendingConfirmPrompt(null);
                conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
                String retryReply = renderSimplePlaceholders(
                    matchedRule.retryPrompt(),
                    rendered.maskedSlotValues()
                );
                return saveAssistantTurn(
                    accountId,
                    bearerToken,
                    conv,
                    state,
                    retryReply,
                    true,
                    false,
                    execResult.httpStatus(),
                    execResult.extractedResponse(),
                    execResult.auditId(),
                    modelUsed,
                    List.of()
                );
            }
        }

        // 执行完成（成功或不可恢复失败）：立即焚毁敏感槽位缓存并复位为 IDLE。
        sensitiveVault.clearSession(accountId, conv.sessionUuid());
        WorkflowRuntimeState resetState = WorkflowRuntimeState.empty();
        conv = persistWorkflow(conv, WorkflowStatus.IDLE, null, resetState);

        String replyText = buildExecutionReply(template, rendered.maskedSlotValues(), execResult);
        return saveAssistantTurn(
            accountId,
            bearerToken,
            conv,
            resetState,
            replyText,
            true,
            execResult.success(),
            execResult.httpStatus(),
            execResult.extractedResponse(),
            execResult.auditId(),
            modelUsed,
            List.of()
        );
    }

    private ChatTurnResponse executeMultiStepAndReply(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        ApiTemplateEntity template,
        List<SafeTemplateRenderer.SlotSpec> specs,
        List<WorkflowStepPayload> workflowSteps,
        Map<String, Object> mergedValues,
        WorkflowRuntimeState state,
        String modelUsed
    ) {
        WorkflowStepExecutor.MultiStepExecutionResult multi = stepExecutor.executeSteps(
            template,
            workflowSteps,
            specs,
            mergedValues,
            accountId,
            conv.id(),
            bearerToken,
            modelUsed,
            true
        );

        if (!multi.success() && multi.lastFailure() != null) {
            ErrorRecoveryRule matchedRule = matchRecoveryRule(
                parseRecoveryRules(template.errorRecoveryRulesJson()),
                multi.lastFailure()
            );
            if (matchedRule != null) {
                String fallbackSlot = matchedRule.targetSlotKey();
                state.getCollectedSlots().remove(fallbackSlot);
                if (state.getSensitiveFilledKeys().remove(fallbackSlot)) {
                    sensitiveVault.clearSlot(accountId, conv.sessionUuid(), fallbackSlot);
                }
                state.setCurrentSlotKey(fallbackSlot);
                state.setPendingConfirmPrompt(null);
                conv = persistWorkflow(conv, WorkflowStatus.SLOT_COLLECTING, template.id(), state);
                String retryReply = renderSimplePlaceholders(
                    matchedRule.retryPrompt(),
                    multi.maskedSlotValues()
                );
                return saveAssistantTurn(
                    accountId,
                    bearerToken,
                    conv,
                    state,
                    retryReply,
                    true,
                    false,
                    multi.lastHttpStatus(),
                    multi.finalExtractedData(),
                    multi.lastAuditId(),
                    modelUsed,
                    multi.stepResults()
                );
            }
        }

        sensitiveVault.clearSession(accountId, conv.sessionUuid());
        WorkflowRuntimeState resetState = WorkflowRuntimeState.empty();
        conv = persistWorkflow(conv, WorkflowStatus.IDLE, null, resetState);

        TargetApiExecutor.TargetExecutionResult summaryTarget = new TargetApiExecutor.TargetExecutionResult(
            multi.lastHttpStatus(),
            multi.success(),
            multi.lastFailure() == null ? null : multi.lastFailure().bizCode(),
            multi.finalExtractedData(),
            null,
            multi.errorMessage(),
            multi.totalLatencyMs(),
            multi.lastAuditId()
        );
        String replyText = buildExecutionReply(template, multi.maskedSlotValues(), summaryTarget);
        return saveAssistantTurn(
            accountId,
            bearerToken,
            conv,
            resetState,
            replyText,
            true,
            multi.success(),
            multi.lastHttpStatus(),
            multi.finalExtractedData(),
            multi.lastAuditId(),
            modelUsed,
            multi.stepResults()
        );
    }

    private String buildExecutionReply(
        ApiTemplateEntity template,
        Map<String, Object> maskedSlots,
        TargetApiExecutor.TargetExecutionResult execResult
    ) {
        if (execResult.success()
            && template.replyMode() == ReplyMode.DIRECT_TEMPLATE
            && template.directReplyTemplate() != null
            && !template.directReplyTemplate().isBlank()) {
            return renderSimplePlaceholders(template.directReplyTemplate(), maskedSlots);
        }

        // 优先调用 LLM 生成自然口语化总结；若 LLM 异常则优雅降级为确定性文本。
        try {
            var optModel = modelRoutingService.findModel(ModelType.LLM, null, template.llmModelId());
            if (optModel.isPresent()) {
                List<LlmChatMessage> messages = WorkflowPromptBuilder.buildResultSummaryMessages(
                    objectMapper,
                    template,
                    execResult.success(),
                    execResult.httpStatus(),
                    execResult.extractedResponse(),
                    execResult.errorMessage()
                );
                LlmChatResult summary = llmChatClient.complete(
                    optModel.get(),
                    new LlmChatRequest(messages, false, 0.3, 400)
                );
                if (summary.content() != null && !summary.content().isBlank()) {
                    return summary.content();
                }
            }
        } catch (RuntimeException ex) {
            LOG.warn("LLM summary failed for template={}, falling back to plain reply", template.templateCode(), ex);
        }

        if (execResult.success()) {
            return "「" + template.name() + "」已执行成功。";
        }
        return "「" + template.name() + "」执行失败"
            + (execResult.httpStatus() != null ? "（HTTP " + execResult.httpStatus() + "）" : "")
            + (execResult.errorMessage() != null ? "：" + execResult.errorMessage() : "。");
    }

    private LookupOutcome tryExecuteLookup(
        long accountId,
        String bearerToken,
        long conversationId,
        List<ApiTemplateSlotEntity> parentSlots,
        ApiTemplateSlotEntity triggerSlot,
        String keyword
    ) {
        Map<String, Object> lookupCfg = parseObjectMap(triggerSlot.lookupConfigJson());
        String lookupCode = readString(lookupCfg.get("lookupTemplateCode"));
        String queryParamKey = readString(lookupCfg.get("queryParamKey"));
        if (lookupCode == null || queryParamKey == null) {
            return new LookupOutcome(false, List.of());
        }
        ApiTemplateEntity lookupTpl = templateRepository.findByTemplateCode(lookupCode).orElse(null);
        if (lookupTpl == null || !lookupTpl.enabled()) {
            return new LookupOutcome(false, List.of());
        }
        TargetServiceEntity svc = targetServiceRepository.findById(lookupTpl.targetServiceId()).orElse(null);
        if (svc == null || !svc.enabled()) {
            return new LookupOutcome(false, List.of());
        }

        List<SafeTemplateRenderer.SlotSpec> lookupSpecs = templateRepository.findSlotsByTemplateId(lookupTpl.id())
            .stream()
            .map(this::toSlotSpec)
            .toList();
        RenderedHttpRequest rendered = renderer.render(
            lookupTpl.httpMethod(),
            svc.baseUrl(),
            lookupTpl.pathTemplate(),
            parseStringMap(lookupTpl.queryTemplateJson()),
            parseStringMap(lookupTpl.headersTemplateJson()),
            lookupTpl.bodyTemplate(),
            lookupSpecs,
            Map.of(queryParamKey, keyword)
        );
        if (!rendered.isReadyToExecute()) {
            return new LookupOutcome(false, List.of());
        }

        TargetApiExecutor.TargetExecutionResult exec = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                accountId,
                conversationId,
                lookupTpl.id(),
                lookupTpl.templateCode(),
                lookupTpl.targetSystemCode(),
                lookupTpl.authMode(),
                bearerToken,
                svc.timeoutMs(),
                lookupTpl.responseExtractPath(),
                rendered,
                null,
                null,
                null
            )
        );
        if (!exec.success() || exec.extractedResponse() == null) {
            return new LookupOutcome(true, List.of());
        }

        // 从联动模板结果提取记录列表（兼容 PageResponse { items: [...] } 与纯 List）。
        List<Map<String, Object>> rows = extractRowMaps(exec.extractedResponse());
        if (rows.isEmpty()) {
            return new LookupOutcome(true, List.of());
        }

        // 收集所有引用同一 lookupTemplateCode 的父模板槽位，以便一次消歧同时填充 userId 和 loginId！
        List<ApiTemplateSlotEntity> linkedSlots = parentSlots.stream()
            .filter(s -> {
                if (s.lookupConfigJson() == null) {
                    return false;
                }
                Map<String, Object> cfg = parseObjectMap(s.lookupConfigJson());
                return lookupCode.equals(readString(cfg.get("lookupTemplateCode")));
            })
            .toList();

        List<LookupCandidate> candidates = new ArrayList<>();
        int idx = 1;
        for (Map<String, Object> row : rows) {
            Map<String, Object> resolved = new LinkedHashMap<>();
            List<String> labelParts = new ArrayList<>();
            for (ApiTemplateSlotEntity ls : linkedSlots) {
                Map<String, Object> cfg = parseObjectMap(ls.lookupConfigJson());
                String valField = extractLeafField(readString(cfg.get("valuePath")));
                String lblField = extractLeafField(readString(cfg.get("labelPath")));
                Object val = valField != null ? row.get(valField) : null;
                Object lbl = lblField != null ? row.get(lblField) : null;
                if (val != null) {
                    resolved.put(ls.slotKey(), val);
                }
                if (lbl != null) {
                    labelParts.add(ls.label() + ":" + lbl + (val != null ? "(" + val + ")" : ""));
                } else if (val != null) {
                    labelParts.add(ls.label() + ":" + val);
                }
            }
            if (!resolved.isEmpty()) {
                String label = labelParts.isEmpty() ? row.toString() : String.join(" | ", labelParts);
                String primaryVal = String.valueOf(resolved.getOrDefault(triggerSlot.slotKey(), idx));
                candidates.add(new LookupCandidate(idx, label, primaryVal, resolved));
                idx++;
            }
        }
        return new LookupOutcome(true, candidates);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractRowMaps(Object extracted) {
        Object source = extracted;
        if (source instanceof Map<?, ?> map && map.get("items") instanceof List<?> items) {
            source = items;
        }
        if (!(source instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> rowMap) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : rowMap.entrySet()) {
                    copy.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                rows.add(copy);
            }
        }
        return rows;
    }

    private static String extractLeafField(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        int dot = path.lastIndexOf('.');
        return dot >= 0 && dot < path.length() - 1 ? path.substring(dot + 1) : path;
    }

    private LookupCandidate matchCandidate(List<LookupCandidate> candidates, String userText) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        Matcher matcher = CHOICE_INDEX_PATTERN.matcher(userText);
        if (matcher.find()) {
            int chosenIdx = Integer.parseInt(matcher.group(1));
            for (LookupCandidate c : candidates) {
                if (c.index() == chosenIdx || String.valueOf(chosenIdx).equals(c.value())) {
                    return c;
                }
            }
        }
        String lower = userText.toLowerCase();
        for (LookupCandidate c : candidates) {
            if (c.label().toLowerCase().contains(lower)) {
                return c;
            }
        }
        return null;
    }

    private ChatTurnResponse performCancel(
        long accountId,
        ConversationEntity conv,
        String modelUsed
    ) {
        sensitiveVault.clearSession(accountId, conv.sessionUuid());
        WorkflowRuntimeState empty = WorkflowRuntimeState.empty();
        conv = persistWorkflow(conv, WorkflowStatus.IDLE, null, empty);
        return saveAssistantTurn(
            accountId,
            conv,
            empty,
            "已取消当前操作，暂存参数已安全清空。请问还需要什么帮助？",
            false,
            null,
            null,
            null,
            null,
            modelUsed
        );
    }

    private List<String> applyExtractedSlots(
        long accountId,
        String sessionUuid,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state,
        JsonNode extractedNode
    ) {
        if (extractedNode == null || !extractedNode.isObject() || extractedNode.isEmpty()) {
            return List.of();
        }
        List<String> errors = new ArrayList<>();
        for (ApiTemplateSlotEntity slot : slots) {
            if (!extractedNode.has(slot.slotKey())) {
                continue;
            }
            JsonNode valNode = extractedNode.get(slot.slotKey());
            if (valNode == null || valNode.isNull()) {
                continue;
            }
            Object rawVal = objectMapper.treeToValue(valNode, Object.class);
            if (rawVal instanceof String str && str.isBlank()) {
                continue;
            }
            String err = validateSingleSlotValue(slot, rawVal);
            if (err != null) {
                state.setCurrentSlotKey(slot.slotKey());
                errors.add(err);
                continue;
            }
            if (slot.sensitive()) {
                sensitiveVault.put(accountId, sessionUuid, slot.slotKey(), String.valueOf(rawVal));
                state.getSensitiveFilledKeys().add(slot.slotKey());
            } else {
                state.getCollectedSlots().put(slot.slotKey(), rawVal);
            }
        }
        return errors;
    }

    private String validateSingleSlotValue(ApiTemplateSlotEntity slot, Object rawVal) {
        SafeTemplateRenderer.SlotSpec spec = toSlotSpec(slot);
        RenderedHttpRequest check = renderer.render(
            baosys.ai.api.module.payloads.HttpMethodType.GET,
            "http://localhost",
            "/check",
            Map.of(),
            Map.of(),
            null,
            List.of(spec),
            Map.of(slot.slotKey(), rawVal)
        );
        return check.validationErrors().get(slot.slotKey());
    }

    private String buildMissingSlotsPrompt(
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> missingRequired
    ) {
        if (template.collectionStrategy() == CollectionStrategy.BATCH_MISSING
            || (template.collectionStrategy() == CollectionStrategy.AUTO_SMART && missingRequired.size() <= 2)) {
            if (missingRequired.size() == 1) {
                return singleSlotPrompt(missingRequired.get(0));
            }
            StringBuilder sb = new StringBuilder("继续「").append(template.name())
                .append("」还需要以下信息：\n");
            for (int i = 0; i < missingRequired.size(); i++) {
                ApiTemplateSlotEntity s = missingRequired.get(i);
                sb.append(i + 1).append(". ").append(singleSlotPrompt(s)).append("\n");
            }
            return sb.toString().trim();
        }
        return singleSlotPrompt(missingRequired.get(0));
    }

    private static String singleSlotPrompt(ApiTemplateSlotEntity slot) {
        if (slot.promptQuestion() != null && !slot.promptQuestion().isBlank()) {
            return slot.promptQuestion();
        }
        return "请提供「" + slot.label() + "」：";
    }

    private String renderConfirmPrompt(
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state
    ) {
        Map<String, Object> maskedMap = buildMaskedParams(slots, state);
        if (template.confirmPromptTemplate() != null && !template.confirmPromptTemplate().isBlank()) {
            return renderSimplePlaceholders(template.confirmPromptTemplate(), maskedMap);
        }
        return "即将执行「" + template.name() + "」，参数：" + maskedMap + "。请问确认执行吗？";
    }

    private static Map<String, Object> buildMaskedParams(
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state
    ) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (ApiTemplateSlotEntity s : slots) {
            if (s.sensitive()) {
                if (state.getSensitiveFilledKeys().contains(s.slotKey())) {
                    map.put(s.slotKey(), "已安全录入");
                }
            } else if (state.getCollectedSlots().containsKey(s.slotKey())) {
                map.put(s.slotKey(), state.getCollectedSlots().get(s.slotKey()));
            }
        }
        return map;
    }

    private static ErrorRecoveryRule matchRecoveryRule(
        List<ErrorRecoveryRule> rules,
        TargetApiExecutor.TargetExecutionResult execResult
    ) {
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        for (ErrorRecoveryRule rule : rules) {
            boolean statusMatch = rule.httpStatus() == null
                || rule.httpStatus().equals(execResult.httpStatus());
            boolean codeMatch = rule.bizCode() == null || rule.bizCode().isBlank()
                || rule.bizCode().equalsIgnoreCase(execResult.bizCode());
            boolean regexMatch = rule.messageRegex() == null || rule.messageRegex().isBlank()
                || (execResult.errorMessage() != null
                    && Pattern.compile(rule.messageRegex()).matcher(execResult.errorMessage()).find());
            if (statusMatch && codeMatch && regexMatch) {
                return rule;
            }
        }
        return null;
    }

    private List<ApiTemplateEntity> loadPermittedTemplates(
        Set<String> userPermissions,
        String sourceSystemCode
    ) {
        return templateRepository.findAllEnabled().stream()
            .filter(tpl -> tpl.requiredPermission() == null
                || tpl.requiredPermission().isBlank()
                || userPermissions.contains(tpl.requiredPermission()))
            .sorted(Comparator.comparingInt(
                tpl -> tpl.targetSystemCode().equalsIgnoreCase(sourceSystemCode) ? 0 : 1
            ))
            .toList();
    }

    private String buildCapabilitiesHelp(List<ApiTemplateEntity> permittedTemplates) {
        if (permittedTemplates.isEmpty()) {
            return "当前没有可用的已启用业务接口模板，请联系管理员在「接口模板与工作流」中配置。";
        }
        StringBuilder sb = new StringBuilder("您可以直接对我说以下业务指令：\n");
        int max = Math.min(permittedTemplates.size(), 8);
        for (int i = 0; i < max; i++) {
            ApiTemplateEntity tpl = permittedTemplates.get(i);
            sb.append("- ").append(tpl.name()).append("（").append(tpl.targetSystemCode()).append("）\n");
        }
        return sb.toString().trim();
    }

    private ConversationEntity getOrCreateConversation(
        long accountId,
        String sessionUuid,
        String sourceSystem,
        String firstUserMessage
    ) {
        if (sessionUuid != null && !sessionUuid.isBlank()) {
            return requireConversation(accountId, sessionUuid.trim());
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
            null
        ));
    }

    private ConversationEntity resetIfExpired(long accountId, ConversationEntity conv) {
        if (conv.workflowStatus() != WorkflowStatus.IDLE
            && conv.expiresAt() != null
            && conv.expiresAt().isBefore(OffsetDateTime.now())) {
            sensitiveVault.clearSession(accountId, conv.sessionUuid());
            return persistWorkflow(conv, WorkflowStatus.IDLE, null, WorkflowRuntimeState.empty());
        }
        return conv;
    }

    private ConversationEntity persistWorkflow(
        ConversationEntity conv,
        WorkflowStatus status,
        Long activeTemplateId,
        WorkflowRuntimeState state
    ) {
        OffsetDateTime expiresAt = status == WorkflowStatus.IDLE
            ? null
            : OffsetDateTime.now().plusMinutes(WORKFLOW_TTL_MINUTES);
        return conversationRepository.updateWorkflowState(
            conv.id(),
            null,
            status,
            activeTemplateId,
            objectMapper.writeValueAsString(state),
            expiresAt
        );
    }

    private ChatTurnResponse saveAssistantTurn(
        long accountId,
        ConversationEntity conv,
        WorkflowRuntimeState state,
        String replyText,
        boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        String llmModelUsed
    ) {
        return saveAssistantTurn(
            accountId,
            null,
            conv,
            state,
            replyText,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            llmModelUsed,
            List.of()
        );
    }

    private ChatTurnResponse saveAssistantTurn(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        WorkflowRuntimeState state,
        String replyText,
        boolean executed,
        Boolean executionSuccess,
        Integer executionHttpStatus,
        Object extractedData,
        Long auditId,
        String llmModelUsed,
        List<WorkflowStepExecutionView> stepResults
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("workflowStatus", conv.workflowStatus().name());
        if (executed) {
            metadata.put("executed", true);
            metadata.put("executionSuccess", executionSuccess);
            metadata.put("httpStatus", executionHttpStatus);
            if (auditId != null) {
                metadata.put("auditId", auditId);
            }
            if (stepResults != null && !stepResults.isEmpty()) {
                metadata.put("stepResults", stepResults);
            }
        }
        conversationRepository.insertMessage(
            conv.id(),
            "ASSISTANT",
            InputMode.TEXT,
            replyText,
            objectMapper.writeValueAsString(metadata)
        );
        WorkflowStateView view = buildWorkflowView(accountId, bearerToken, conv, state);
        return new ChatTurnResponse(
            conv.sessionUuid(),
            replyText,
            view,
            executed,
            executionSuccess,
            executionHttpStatus,
            extractedData,
            auditId,
            llmModelUsed,
            stepResults == null ? List.of() : stepResults
        );
    }

    private WorkflowStateView buildWorkflowView(
        long accountId,
        String bearerToken,
        ConversationEntity conv,
        WorkflowRuntimeState state
    ) {
        if (conv.workflowStatus() == WorkflowStatus.IDLE || conv.activeTemplateId() == null) {
            return new WorkflowStateView(
                WorkflowStatus.IDLE,
                null,
                null,
                null,
                null,
                false,
                List.of(),
                List.of(),
                null,
                null,
                List.of()
            );
        }
        ApiTemplateEntity template = templateRepository.findById(conv.activeTemplateId()).orElse(null);
        if (template == null) {
            return new WorkflowStateView(
                WorkflowStatus.IDLE,
                null,
                null,
                null,
                null,
                false,
                List.of(),
                List.of(),
                null,
                null,
                List.of()
            );
        }
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        List<WorkflowStepPayload> workflowSteps = parseWorkflowSteps(template.workflowStepsJson());
        List<String> stepNames = workflowSteps.stream().map(WorkflowStepPayload::name).toList();

        List<WorkflowSlotState> slotViews = new ArrayList<>(slots.size());
        Map<String, String> slotLabels = new LinkedHashMap<>();
        String currentLabel = null;
        boolean currentSensitive = false;
        for (ApiTemplateSlotEntity s : slots) {
            slotLabels.put(s.slotKey(), s.label());
            boolean filled = isSlotFilled(accountId, conv.sessionUuid(), s, state);
            String displayVal = null;
            if (filled) {
                displayVal = s.sensitive()
                    ? SafeTemplateRenderer.MASKED_VALUE
                    : formatSummaryValue(state.getCollectedSlots().get(s.slotKey()));
            }
            if (s.slotKey().equals(state.getCurrentSlotKey())) {
                currentLabel = s.label();
                currentSensitive = s.sensitive();
            }
            slotViews.add(new WorkflowSlotState(
                s.slotKey(),
                s.label(),
                s.valueType(),
                s.required(),
                s.sensitive(),
                filled,
                displayVal,
                s.promptQuestion()
            ));
        }

        WorkflowActiveWidget activeWidget = null;
        if (conv.workflowStatus() == WorkflowStatus.SLOT_COLLECTING) {
            activeWidget = buildActiveWidget(accountId, bearerToken, conv.sessionUuid(), template, slots, state);
        }

        PendingConfirmation pending = null;
        if (conv.workflowStatus() == WorkflowStatus.WAITING_CONFIRM) {
            List<String> stepSummaries = workflowSteps.isEmpty()
                ? List.of(template.httpMethod().name() + " " + template.pathTemplate())
                : workflowSteps.stream()
                    .map(step -> step.name() + " (" + step.httpMethod().name() + " " + step.pathTemplate() + ")")
                    .toList();
            pending = new PendingConfirmation(
                template.templateCode(),
                template.name(),
                template.riskLevel(),
                state.getPendingConfirmPrompt(),
                buildMaskedParams(slots, state),
                slotLabels,
                stepSummaries
            );
        }

        return new WorkflowStateView(
            conv.workflowStatus(),
            template.templateCode(),
            template.name(),
            state.getCurrentSlotKey(),
            currentLabel,
            currentSensitive,
            slotViews,
            state.getLookupCandidates(),
            pending,
            activeWidget,
            stepNames
        );
    }

    private WorkflowActiveWidget buildActiveWidget(
        long accountId,
        String bearerToken,
        String sessionUuid,
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots,
        WorkflowRuntimeState state
    ) {
        List<ApiTemplateSlotEntity> missingRequired = slots.stream()
            .filter(s -> s.required() && !isSlotFilled(accountId, sessionUuid, s, state))
            .toList();

        ApiTemplateSlotEntity focused = findSlot(slots, state.getCurrentSlotKey());

        // 若是微表单采集策略，且当前并非在单独修改已填槽位，则将缺失槽位合并成一张微表单卡片！
        boolean editingFilledSlot = focused != null && isSlotFilled(accountId, sessionUuid, focused, state);
        boolean preferMiniForm = !editingFilledSlot
            && (template.collectionStrategy() == CollectionStrategy.BATCH_MISSING
                || (template.collectionStrategy() == CollectionStrategy.AUTO_SMART
                    && missingRequired.size() > 1));

        if (preferMiniForm) {
            List<ApiTemplateSlotEntity> formSlots = missingRequired.stream()
                .filter(widgetOptionLoader::canGroupInMiniForm)
                .toList();
            if (formSlots.size() > 1) {
                List<WorkflowWidgetField> fields = formSlots.stream()
                    .map(s -> widgetOptionLoader.buildField(
                        template,
                        s,
                        state.getCollectedSlots().get(s.slotKey()),
                        bearerToken
                    ))
                    .toList();
                return new WorkflowActiveWidget(
                    "MINI_FORM",
                    "请补全「" + template.name() + "」所需参数",
                    "一次性填写以下信息后点击提交（密码等敏感字段将直接进入加密保险箱，不经大模型）。",
                    "提交参数",
                    fields
                );
            }
        }

        ApiTemplateSlotEntity target = focused != null
            ? focused
            : (missingRequired.isEmpty() ? null : missingRequired.get(0));
        if (target == null) {
            return null;
        }
        WorkflowWidgetField field = widgetOptionLoader.buildField(
            template,
            target,
            state.getCollectedSlots().get(target.slotKey()),
            bearerToken
        );
        String desc = target.sensitive()
            ? "敏感信息将直入内存 AES-GCM 保险箱，不发给大模型、不落库、不记录日志。"
            : (target.promptQuestion() != null && !target.promptQuestion().isBlank()
                ? target.promptQuestion()
                : "可通过下方小组件快捷录入，也可直接语音或文字回复。");
        return new WorkflowActiveWidget(
            "SINGLE",
            target.label(),
            desc,
            target.sensitive() ? "安全提交" : "确认提交",
            List.of(field)
        );
    }

    private boolean isSlotFilled(
        long accountId,
        String sessionUuid,
        ApiTemplateSlotEntity slot,
        WorkflowRuntimeState state
    ) {
        if (slot.sensitive()) {
            return state.getSensitiveFilledKeys().contains(slot.slotKey())
                && sensitiveVault.contains(accountId, sessionUuid, slot.slotKey());
        }
        return state.getCollectedSlots().containsKey(slot.slotKey())
            && state.getCollectedSlots().get(slot.slotKey()) != null;
    }

    private boolean isCurrentSlotSensitive(ConversationEntity conv, WorkflowRuntimeState state) {
        if (conv.workflowStatus() != WorkflowStatus.SLOT_COLLECTING
            || conv.activeTemplateId() == null
            || state.getCurrentSlotKey() == null) {
            return false;
        }
        return templateRepository.findSlotsByTemplateId(conv.activeTemplateId()).stream()
            .anyMatch(s -> s.slotKey().equals(state.getCurrentSlotKey()) && s.sensitive());
    }

    private List<LlmChatMessage> loadRecentHistory(long conversationId) {
        List<ChatMessageEntity> recent = conversationRepository.findMessages(conversationId, 6);
        List<LlmChatMessage> history = new ArrayList<>();
        for (ChatMessageEntity msg : recent) {
            String role = "USER".equalsIgnoreCase(msg.role()) ? "user" : "assistant";
            history.add(new LlmChatMessage(role, msg.content()));
        }
        return history;
    }

    private ConversationEntity requireConversation(long accountId, String sessionUuid) {
        return conversationRepository.findByUuidAndAccount(sessionUuid, accountId)
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_301",
                "会话不存在或无权访问"
            ));
    }

    private ApiTemplateEntity requireActiveTemplate(ConversationEntity conv) {
        if (conv.activeTemplateId() == null) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_304", "当前会话未绑定活动模板");
        }
        return templateRepository.findById(conv.activeTemplateId())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_101",
                "当前绑定的接口模板已被删除"
            ));
    }

    private static ApiTemplateSlotEntity findSlot(List<ApiTemplateSlotEntity> slots, String key) {
        if (key == null) {
            return null;
        }
        return slots.stream().filter(s -> s.slotKey().equals(key)).findFirst().orElse(null);
    }

    private static boolean isCancelText(String text) {
        String normalized = text.trim().toLowerCase();
        return CANCEL_KEYWORDS.contains(normalized);
    }

    private static boolean isConfirmText(String text) {
        String normalized = text.trim().toLowerCase();
        return CONFIRM_KEYWORDS.contains(normalized);
    }

    private static String renderSimplePlaceholders(String template, Map<String, Object> values) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object val = values.get(key);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(val == null ? "" : String.valueOf(val)));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private JsonNode parseJsonObjectSafe(String raw) {
        String cleaned = OpenAiCompatibleLlmChatClient.stripJsonFence(raw);
        try {
            JsonNode node = objectMapper.readTree(cleaned);
            if (node != null && node.isObject()) {
                return node;
            }
        } catch (RuntimeException ex) {
            LOG.debug("Failed to parse LLM JSON output: {}", cleaned, ex);
        }
        return objectMapper.createObjectNode();
    }

    private WorkflowRuntimeState parseState(String json) {
        if (json == null || json.isBlank() || "{}".equals(json.trim())) {
            return WorkflowRuntimeState.empty();
        }
        try {
            WorkflowRuntimeState state = objectMapper.readValue(json, WorkflowRuntimeState.class);
            return state == null ? WorkflowRuntimeState.empty() : state;
        } catch (RuntimeException ex) {
            return WorkflowRuntimeState.empty();
        }
    }

    private ChatMessageResponse toMessageResponse(ChatMessageEntity entity) {
        return new ChatMessageResponse(
            entity.id(),
            entity.role(),
            entity.inputMode(),
            entity.content(),
            parseObjectMap(entity.metadataJson()),
            entity.createdAt()
        );
    }

    private SafeTemplateRenderer.SlotSpec toSlotSpec(ApiTemplateSlotEntity slot) {
        return new SafeTemplateRenderer.SlotSpec(
            slot.slotKey(),
            slot.label(),
            slot.valueType(),
            slot.required(),
            parseObjectMap(slot.validationJson()),
            parseAnyJson(slot.defaultValueJson()),
            slot.sensitive()
        );
    }

    private Map<String, String> parseStringMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, String> parsed = objectMapper.readValue(json, STRING_MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
    }

    private Map<String, Object> parseObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, OBJECT_MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
    }

    private List<ErrorRecoveryRule> parseRecoveryRules(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<ErrorRecoveryRule> parsed = objectMapper.readValue(json, RECOVERY_LIST_TYPE);
        return parsed == null ? List.of() : parsed;
    }

    private List<WorkflowStepPayload> parseWorkflowSteps(String json) {
        if (json == null || json.isBlank() || "[]".equals(json.trim())) {
            return List.of();
        }
        List<WorkflowStepPayload> parsed = objectMapper.readValue(json, STEP_LIST_TYPE);
        return parsed == null ? List.of() : parsed;
    }

    private static boolean isBlankSlotInput(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String str) {
            return str.isBlank();
        }
        if (value instanceof Collection<?> col) {
            return col.isEmpty();
        }
        return false;
    }

    private static String formatSummaryValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Boolean bool) {
            return bool ? "是" : "否";
        }
        if (value instanceof Collection<?> col) {
            if (col.size() <= 4) {
                return col.stream().map(String::valueOf).reduce((a, b) -> a + ", " + b).orElse("[]");
            }
            return col.size() + " 项";
        }
        return String.valueOf(value);
    }

    private Object parseAnyJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, Object.class);
    }

    private static String readNullableText(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        String text = node.asString("").trim();
        return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
    }

    private static String readString(Object val) {
        if (val == null) {
            return null;
        }
        String str = String.valueOf(val).trim();
        return str.isEmpty() ? null : str;
    }

    private record LookupOutcome(boolean handled, List<LookupCandidate> candidates) {}
}
