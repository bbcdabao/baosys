package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.CreateApiTemplateRequest;
import baosys.ai.api.module.payloads.DryRunTemplateRequest;
import baosys.ai.api.module.payloads.ErrorRecoveryRule;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetConfig;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TemplateSlotPayload;
import baosys.ai.api.module.payloads.UpdateApiTemplateRequest;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.api.module.responses.ApiTemplateDetailResponse;
import baosys.ai.api.module.responses.ApiTemplateSummaryResponse;
import baosys.ai.api.module.responses.DryRunTemplateResponse;
import baosys.ai.api.module.responses.TemplateSlotResponse;
import baosys.ai.api.module.responses.WorkflowStepExecutionView;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.outbound.OutboundEndpointResolver;
import baosys.ai.infra.outbound.OutboundPathGuard;
import baosys.ai.infra.outbound.OutboundStaticHeaderService;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.RenderedHttpRequest;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.ai.infra.template.WorkflowStepExecutor;
import baosys.common.api.PageResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 接口调用模板与工作流配置应用服务，负责模板/槽位 CRUD、克隆、启停与在线沙箱调试。
 */
@Service
public class ApiTemplateAppService {

    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ErrorRecoveryRule>> RECOVERY_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<WorkflowStepPayload>> STEP_LIST_TYPE = new TypeReference<>() {};

    private final ApiTemplateRepository templateRepository;
    private final TargetServiceRepository targetServiceRepository;
    private final ModelProviderRepository modelProviderRepository;
    private final SafeTemplateRenderer renderer;
    private final TargetApiExecutor executor;
    private final WorkflowStepExecutor stepExecutor;
    private final OutboundEndpointResolver endpointResolver;
    private final OutboundStaticHeaderService staticHeaderService;
    private final ObjectMapper objectMapper;

    public ApiTemplateAppService(
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        ModelProviderRepository modelProviderRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor executor,
        ObjectMapper objectMapper
    ) {
        this(
            templateRepository,
            targetServiceRepository,
            modelProviderRepository,
            renderer,
            executor,
            new WorkflowStepExecutor(targetServiceRepository, renderer, executor, objectMapper),
            OutboundEndpointResolver.staticOnly(),
            new OutboundStaticHeaderService(
                new AesGcmCryptoService(new AiCryptoProperties()),
                objectMapper
            ),
            objectMapper
        );
    }

    @Autowired
    public ApiTemplateAppService(
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        ModelProviderRepository modelProviderRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor executor,
        WorkflowStepExecutor stepExecutor,
        OutboundEndpointResolver endpointResolver,
        OutboundStaticHeaderService staticHeaderService,
        ObjectMapper objectMapper
    ) {
        this.templateRepository = templateRepository;
        this.targetServiceRepository = targetServiceRepository;
        this.modelProviderRepository = modelProviderRepository;
        this.renderer = renderer;
        this.executor = executor;
        this.stepExecutor = stepExecutor;
        this.endpointResolver = endpointResolver;
        this.staticHeaderService = staticHeaderService;
        this.objectMapper = objectMapper;
    }

    public PageResponse<ApiTemplateSummaryResponse> list(
        String targetSystemCode,
        RiskLevel riskLevel,
        Boolean enabled,
        String keyword,
        int page,
        int size
    ) {
        int offset = Math.multiplyExact(page, size);
        long total = templateRepository.count(targetSystemCode, riskLevel, enabled, keyword);
        if (total == 0L) {
            return PageResponse.of(List.of(), 0L, page, size);
        }
        List<ApiTemplateEntity> entities = templateRepository.findPage(
            targetSystemCode,
            riskLevel,
            enabled,
            keyword,
            offset,
            size
        );
        Map<Long, String> serviceNames = new HashMap<>();
        List<ApiTemplateSummaryResponse> items = new ArrayList<>(entities.size());
        for (ApiTemplateEntity entity : entities) {
            String serviceName = serviceNames.computeIfAbsent(
                entity.targetServiceId(),
                id -> targetServiceRepository.findById(id).map(TargetServiceEntity::name).orElse("")
            );
            int slotCount = templateRepository.countSlotsByTemplateId(entity.id());
            items.add(toSummary(entity, serviceName, slotCount));
        }
        return PageResponse.of(items, total, page, size);
    }

    public ApiTemplateDetailResponse getById(long id) {
        ApiTemplateEntity entity = requireTemplate(id);
        TargetServiceEntity service = requireTargetService(entity.targetServiceId());
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(entity.id());
        return toDetail(entity, service, slots);
    }

    @Transactional
    public ApiTemplateDetailResponse create(long accountId, CreateApiTemplateRequest request) {
        String templateCode = request.templateCode().trim();
        if (templateRepository.existsByTemplateCode(templateCode)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_101",
                "接口模板编码已存在: " + templateCode
            );
        }
        TargetServiceEntity targetService = requireTargetService(request.targetServiceId());
        validateOptionalModels(request.llmModelId(), request.ttsModelId());
        List<WorkflowStepPayload> workflowSteps = request.workflowSteps() == null
            ? List.of()
            : request.workflowSteps();
        validateStepServices(workflowSteps);
        renderer.validateWorkflowDefinition(
            request.pathTemplate(),
            request.queryTemplate(),
            request.headersTemplate(),
            request.bodyTemplate(),
            request.slots(),
            request.errorRecoveryRules(),
            workflowSteps
        );

        ApiTemplateEntity toInsert = new ApiTemplateEntity(
            0L,
            templateCode,
            request.name().trim(),
            request.targetSystemCode().trim(),
            targetService.id(),
            request.intentDescription().trim(),
            toJson(request.sampleUtterances() == null ? List.of() : request.sampleUtterances()),
            normalizeBlank(request.requiredPermission()),
            request.httpMethod(),
            request.pathTemplate().trim(),
            toJson(request.queryTemplate() == null ? Map.of() : request.queryTemplate()),
            toJson(request.headersTemplate() == null ? Map.of() : request.headersTemplate()),
            normalizeBlank(request.bodyTemplate()),
            request.authMode() == null ? targetService.defaultAuthMode() : request.authMode(),
            request.collectionStrategy() == null ? CollectionStrategy.ONE_BY_ONE : request.collectionStrategy(),
            request.riskLevel() == null ? RiskLevel.READ : request.riskLevel(),
            Boolean.TRUE.equals(request.confirmRequired()),
            normalizeBlank(request.confirmPromptTemplate()),
            toJson(request.errorRecoveryRules() == null ? List.of() : request.errorRecoveryRules()),
            normalizeBlank(request.responseExtractPath()),
            request.replyMode() == null ? ReplyMode.LLM_SUMMARY : request.replyMode(),
            normalizeBlank(request.answerPrompt()),
            normalizeBlank(request.directReplyTemplate()),
            request.llmModelId(),
            request.ttsModelId(),
            1,
            request.enabled() == null || request.enabled(),
            accountId,
            null,
            null,
            toJson(workflowSteps)
        );

        ApiTemplateEntity saved;
        try {
            saved = templateRepository.insert(toInsert);
        } catch (DataIntegrityViolationException ex) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_101",
                "接口模板编码已存在: " + templateCode
            );
        }

        List<ApiTemplateSlotEntity> slotEntities = toSlotEntities(saved.id(), request.slots());
        templateRepository.replaceSlots(saved.id(), slotEntities);
        List<ApiTemplateSlotEntity> persistedSlots = templateRepository.findSlotsByTemplateId(saved.id());
        return toDetail(saved, targetService, persistedSlots);
    }

    @Transactional
    public ApiTemplateDetailResponse update(long id, UpdateApiTemplateRequest request) {
        ApiTemplateEntity existing = requireTemplate(id);
        TargetServiceEntity targetService = requireTargetService(request.targetServiceId());
        validateOptionalModels(request.llmModelId(), request.ttsModelId());
        List<WorkflowStepPayload> workflowSteps = request.workflowSteps() == null
            ? parseWorkflowSteps(existing.workflowStepsJson())
            : request.workflowSteps();
        validateStepServices(workflowSteps);
        renderer.validateWorkflowDefinition(
            request.pathTemplate(),
            request.queryTemplate(),
            request.headersTemplate(),
            request.bodyTemplate(),
            request.slots(),
            request.errorRecoveryRules(),
            workflowSteps
        );

        ApiTemplateEntity toUpdate = new ApiTemplateEntity(
            existing.id(),
            existing.templateCode(),
            request.name().trim(),
            request.targetSystemCode().trim(),
            targetService.id(),
            request.intentDescription().trim(),
            toJson(request.sampleUtterances() == null ? List.of() : request.sampleUtterances()),
            normalizeBlank(request.requiredPermission()),
            request.httpMethod(),
            request.pathTemplate().trim(),
            toJson(request.queryTemplate() == null ? Map.of() : request.queryTemplate()),
            toJson(request.headersTemplate() == null ? Map.of() : request.headersTemplate()),
            normalizeBlank(request.bodyTemplate()),
            request.authMode() == null ? existing.authMode() : request.authMode(),
            request.collectionStrategy() == null
                ? existing.collectionStrategy()
                : request.collectionStrategy(),
            request.riskLevel() == null ? existing.riskLevel() : request.riskLevel(),
            request.confirmRequired() == null ? existing.confirmRequired() : request.confirmRequired(),
            normalizeBlank(request.confirmPromptTemplate()),
            toJson(request.errorRecoveryRules() == null ? List.of() : request.errorRecoveryRules()),
            normalizeBlank(request.responseExtractPath()),
            request.replyMode() == null ? existing.replyMode() : request.replyMode(),
            normalizeBlank(request.answerPrompt()),
            normalizeBlank(request.directReplyTemplate()),
            request.llmModelId(),
            request.ttsModelId(),
            existing.version(),
            request.enabled() == null ? existing.enabled() : request.enabled(),
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt(),
            toJson(workflowSteps)
        );

        ApiTemplateEntity updated = templateRepository.update(toUpdate);
        if (request.slots() != null) {
            templateRepository.replaceSlots(updated.id(), toSlotEntities(updated.id(), request.slots()));
        }
        List<ApiTemplateSlotEntity> persistedSlots = templateRepository.findSlotsByTemplateId(updated.id());
        return toDetail(updated, targetService, persistedSlots);
    }

    @Transactional
    public ApiTemplateDetailResponse setEnabled(long id, boolean enabled) {
        requireTemplate(id);
        ApiTemplateEntity updated = templateRepository.updateEnabled(id, enabled);
        TargetServiceEntity service = requireTargetService(updated.targetServiceId());
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(updated.id());
        return toDetail(updated, service, slots);
    }

    @Transactional
    public ApiTemplateDetailResponse cloneTemplate(long accountId, long id) {
        ApiTemplateEntity source = requireTemplate(id);
        TargetServiceEntity service = requireTargetService(source.targetServiceId());
        List<ApiTemplateSlotEntity> sourceSlots = templateRepository.findSlotsByTemplateId(source.id());

        String copyCode = generateUniqueCopyCode(source.templateCode());
        ApiTemplateEntity clone = new ApiTemplateEntity(
            0L,
            copyCode,
            truncateName(source.name() + " (副本)"),
            source.targetSystemCode(),
            source.targetServiceId(),
            source.intentDescription(),
            source.sampleUtterancesJson(),
            source.requiredPermission(),
            source.httpMethod(),
            source.pathTemplate(),
            source.queryTemplateJson(),
            source.headersTemplateJson(),
            source.bodyTemplate(),
            source.authMode(),
            source.collectionStrategy(),
            source.riskLevel(),
            source.confirmRequired(),
            source.confirmPromptTemplate(),
            source.errorRecoveryRulesJson(),
            source.responseExtractPath(),
            source.replyMode(),
            source.answerPrompt(),
            source.directReplyTemplate(),
            source.llmModelId(),
            source.ttsModelId(),
            1,
            false,
            accountId,
            null,
            null,
            source.workflowStepsJson()
        );
        ApiTemplateEntity saved = templateRepository.insert(clone);
        templateRepository.replaceSlots(saved.id(), sourceSlots);
        return toDetail(saved, service, templateRepository.findSlotsByTemplateId(saved.id()));
    }

    @Transactional
    public void delete(long id) {
        int deleted = templateRepository.deleteById(id);
        if (deleted == 0) {
            throw new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_101", "接口模板不存在");
        }
    }

    /**
     * 在线调试（Dry-Run）：在事务外渲染模板并按需透传当前用户 JWT 调用下游白名单服务。
     */
    public DryRunTemplateResponse dryRun(
        long accountId,
        String bearerToken,
        DryRunTemplateRequest request
    ) {
        ApiTemplateEntity template = resolveTemplateForDryRun(request);
        TargetServiceEntity service = requireTargetService(template.targetServiceId());
        List<ApiTemplateSlotEntity> slotEntities = templateRepository.findSlotsByTemplateId(template.id());

        List<SafeTemplateRenderer.SlotSpec> slotSpecs = slotEntities.stream()
            .map(this::toSlotSpec)
            .toList();

        List<WorkflowStepPayload> workflowSteps = parseWorkflowSteps(template.workflowStepsJson());
        if (!workflowSteps.isEmpty()) {
            return dryRunMultiStep(accountId, bearerToken, template, slotSpecs, workflowSteps, request);
        }

        boolean executeHttp = Boolean.TRUE.equals(request.executeHttp());
        String resolvedBaseUrl = executeHttp
            ? endpointResolver.resolveBaseUrl(service).baseUrl()
            : endpointResolver.resolvePreviewBaseUrl(service);

        RenderedHttpRequest rendered = renderer.render(
            template.httpMethod(),
            resolvedBaseUrl,
            template.pathTemplate(),
            parseStringMap(template.queryTemplateJson()),
            parseStringMap(template.headersTemplateJson()),
            template.bodyTemplate(),
            slotSpecs,
            request.slotValues()
        );

        Map<String, String> previewHeaders = new LinkedHashMap<>(rendered.maskedHeaders());
        if (template.authMode() == TargetAuthMode.USER_JWT_PASSTHROUGH) {
            previewHeaders.put("Authorization", "Bearer ****** (透传当前用户 JWT)");
        } else if (template.authMode() == TargetAuthMode.STATIC_HEADER) {
            previewHeaders.putAll(staticHeaderService.parseMaskMap(service.staticHeadersMaskJson()));
        }

        if (!executeHttp || !rendered.isReadyToExecute()) {
            return new DryRunTemplateResponse(
                template.templateCode(),
                rendered.method(),
                rendered.maskedUrl(),
                previewHeaders,
                rendered.maskedBody(),
                rendered.missingRequiredSlots(),
                rendered.validationErrors(),
                false,
                null,
                rendered.isReadyToExecute(),
                null,
                null,
                rendered.isReadyToExecute() ? null : "存在缺失必填参数或校验不通过的槽位",
                0,
                null
            );
        }

        if (!service.enabled()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_108",
                "绑定的出站服务已停用: " + service.serviceCode()
            );
        }

        OutboundPathGuard.validateResolvedUrl(
            rendered.resolvedUrl(),
            resolvedBaseUrl,
            staticHeaderService.parseAllowedPathPrefixes(service.allowedPathPrefixesJson()),
            service.serviceCode()
        );

        Map<String, String> staticHeaders = template.authMode() == TargetAuthMode.STATIC_HEADER
            ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
            : Map.of();

        TargetApiExecutor.TargetExecutionResult result = executor.execute(
            new TargetApiExecutor.ExecutionCommand(
                accountId,
                null,
                template.id(),
                template.templateCode(),
                template.targetSystemCode(),
                template.authMode(),
                bearerToken,
                staticHeaders,
                service.effectiveResponseProtocol(),
                service.successCodes(),
                service.timeoutMs(),
                template.responseExtractPath(),
                rendered,
                null,
                null,
                null
            )
        );

        return new DryRunTemplateResponse(
            template.templateCode(),
            rendered.method(),
            rendered.maskedUrl(),
            previewHeaders,
            rendered.maskedBody(),
            List.of(),
            Map.of(),
            true,
            result.httpStatus(),
            result.success(),
            result.extractedResponse(),
            result.rawResponsePreview(),
            result.errorMessage(),
            result.latencyMs(),
            result.auditId()
        );
    }

    private DryRunTemplateResponse dryRunMultiStep(
        long accountId,
        String bearerToken,
        ApiTemplateEntity template,
        List<SafeTemplateRenderer.SlotSpec> slotSpecs,
        List<WorkflowStepPayload> workflowSteps,
        DryRunTemplateRequest request
    ) {
        // 先校验槽位完整性与类型合法性。
        RenderedHttpRequest slotCheck = renderer.render(
            template.httpMethod(),
            "http://localhost",
            "/slot-check",
            Map.of(),
            Map.of(),
            null,
            slotSpecs,
            request.slotValues()
        );
        boolean executeHttp = Boolean.TRUE.equals(request.executeHttp()) && slotCheck.isReadyToExecute();
        WorkflowStepExecutor.MultiStepExecutionResult multi = stepExecutor.executeSteps(
            template,
            workflowSteps,
            slotSpecs,
            request.slotValues() == null ? Map.of() : request.slotValues(),
            accountId,
            null,
            bearerToken,
            null,
            executeHttp
        );

        WorkflowStepExecutionView firstStep = multi.stepResults().isEmpty() ? null : multi.stepResults().get(0);
        Map<String, String> previewHeaders = new LinkedHashMap<>();
        if (template.authMode() == TargetAuthMode.USER_JWT_PASSTHROUGH) {
            previewHeaders.put("Authorization", "Bearer ****** (透传当前用户 JWT)");
        }
        String errMsg = !slotCheck.isReadyToExecute()
            ? "存在缺失必填参数或校验不通过的槽位"
            : multi.errorMessage();

        return new DryRunTemplateResponse(
            template.templateCode(),
            firstStep == null ? template.httpMethod() : firstStep.httpMethod(),
            firstStep == null ? template.pathTemplate() : firstStep.maskedUrl(),
            previewHeaders,
            firstStep == null ? null : firstStep.maskedBody(),
            slotCheck.missingRequiredSlots(),
            slotCheck.validationErrors(),
            executeHttp,
            multi.lastHttpStatus(),
            slotCheck.isReadyToExecute() && multi.success(),
            multi.finalExtractedData(),
            null,
            errMsg,
            multi.totalLatencyMs(),
            multi.lastAuditId(),
            multi.stepResults()
        );
    }

    private void validateStepServices(List<WorkflowStepPayload> steps) {
        if (steps == null || steps.isEmpty()) {
            return;
        }
        for (WorkflowStepPayload step : steps) {
            if (step.targetServiceId() != null) {
                requireTargetService(step.targetServiceId());
            }
        }
    }

    private ApiTemplateEntity resolveTemplateForDryRun(DryRunTemplateRequest request) {
        if (request.templateId() != null) {
            return requireTemplate(request.templateId());
        }
        if (request.templateCode() != null && !request.templateCode().isBlank()) {
            return templateRepository.findByTemplateCode(request.templateCode().trim())
                .orElseThrow(() -> new AiBusinessException(
                    HttpStatus.NOT_FOUND,
                    "AI_404_101",
                    "接口模板不存在: " + request.templateCode()
                ));
        }
        throw new AiBusinessException(
            HttpStatus.BAD_REQUEST,
            "AI_400_107",
            "调试请求必须提供 templateId 或 templateCode"
        );
    }

    private ApiTemplateEntity requireTemplate(long id) {
        return templateRepository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_101",
            "接口模板不存在"
        ));
    }

    private TargetServiceEntity requireTargetService(long id) {
        return targetServiceRepository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.BAD_REQUEST,
            "AI_400_109",
            "绑定的目标服务白名单不存在: " + id
        ));
    }

    private void validateOptionalModels(Long llmModelId, Long ttsModelId) {
        if (llmModelId != null) {
            ModelProviderEntity llm = modelProviderRepository.findById(llmModelId)
                .orElseThrow(() -> new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_110",
                    "指定的 LLM 模型不存在: " + llmModelId
                ));
            if (llm.modelType() != ModelType.LLM) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_110",
                    "绑定的 llmModelId 必须是 LLM 类型模型"
                );
            }
        }
        if (ttsModelId != null) {
            ModelProviderEntity tts = modelProviderRepository.findById(ttsModelId)
                .orElseThrow(() -> new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_110",
                    "指定的 TTS 模型不存在: " + ttsModelId
                ));
            if (tts.modelType() != ModelType.TTS) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_110",
                    "绑定的 ttsModelId 必须是 TTS 类型模型"
                );
            }
        }
    }

    private String generateUniqueCopyCode(String baseCode) {
        String prefix = baseCode.length() > 54 ? baseCode.substring(0, 54) : baseCode;
        String candidate = prefix + "_COPY";
        int index = 2;
        while (templateRepository.existsByTemplateCode(candidate)) {
            candidate = prefix + "_COPY_" + index;
            index++;
        }
        return candidate;
    }

    private static String truncateName(String name) {
        return name.length() <= 128 ? name : name.substring(0, 128);
    }

    private List<ApiTemplateSlotEntity> toSlotEntities(long templateId, List<TemplateSlotPayload> payloads) {
        if (payloads == null || payloads.isEmpty()) {
            return List.of();
        }
        List<ApiTemplateSlotEntity> list = new ArrayList<>(payloads.size());
        int orderStep = 10;
        for (TemplateSlotPayload payload : payloads) {
            SlotValueType valueType = payload.valueType() == null ? SlotValueType.STRING : payload.valueType();
            boolean sensitive = valueType == SlotValueType.PASSWORD || Boolean.TRUE.equals(payload.sensitive());
            boolean required = payload.required() == null || payload.required();
            int askOrder = payload.askOrder() == null ? orderStep : payload.askOrder();
            orderStep += 10;
            list.add(new ApiTemplateSlotEntity(
                0L,
                templateId,
                payload.slotKey().trim(),
                payload.label().trim(),
                valueType,
                required,
                askOrder,
                normalizeBlank(payload.extractHint()),
                normalizeBlank(payload.promptQuestion()),
                toJson(payload.validation() == null ? Map.of() : payload.validation()),
                payload.defaultValue() == null ? null : toJson(payload.defaultValue()),
                sensitive,
                payload.lookupConfig() == null ? null : toJson(payload.lookupConfig()),
                payload.widgetConfig() == null ? null : toJson(payload.widgetConfig())
            ));
        }
        return list;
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

    private ApiTemplateSummaryResponse toSummary(
        ApiTemplateEntity entity,
        String targetServiceName,
        int slotCount
    ) {
        List<WorkflowStepPayload> steps = parseWorkflowSteps(entity.workflowStepsJson());
        int stepCount = steps.isEmpty() ? 1 : steps.size();
        return new ApiTemplateSummaryResponse(
            entity.id(),
            entity.templateCode(),
            entity.name(),
            entity.targetSystemCode(),
            entity.targetServiceId(),
            targetServiceName,
            entity.requiredPermission(),
            entity.httpMethod(),
            entity.pathTemplate(),
            entity.authMode(),
            entity.collectionStrategy(),
            entity.riskLevel(),
            entity.confirmRequired(),
            entity.replyMode(),
            slotCount,
            stepCount,
            entity.version(),
            entity.enabled(),
            entity.createdBy(),
            entity.createdAt(),
            entity.updatedAt()
        );
    }

    private ApiTemplateDetailResponse toDetail(
        ApiTemplateEntity entity,
        TargetServiceEntity service,
        List<ApiTemplateSlotEntity> slots
    ) {
        List<TemplateSlotResponse> slotResponses = slots.stream()
            .map(s -> new TemplateSlotResponse(
                s.id(),
                s.slotKey(),
                s.label(),
                s.valueType(),
                s.required(),
                s.askOrder(),
                s.extractHint(),
                s.promptQuestion(),
                parseObjectMap(s.validationJson()),
                parseAnyJson(s.defaultValueJson()),
                s.sensitive(),
                s.lookupConfigJson() == null ? null : parseObjectMap(s.lookupConfigJson()),
                parseWidgetConfig(s.widgetConfigJson())
            ))
            .toList();

        return new ApiTemplateDetailResponse(
            entity.id(),
            entity.templateCode(),
            entity.name(),
            entity.targetSystemCode(),
            entity.targetServiceId(),
            service.serviceCode(),
            service.name(),
            service.displayEndpoint(),
            entity.intentDescription(),
            parseStringList(entity.sampleUtterancesJson()),
            entity.requiredPermission(),
            entity.httpMethod(),
            entity.pathTemplate(),
            parseStringMap(entity.queryTemplateJson()),
            parseStringMap(entity.headersTemplateJson()),
            entity.bodyTemplate(),
            entity.authMode(),
            entity.collectionStrategy(),
            entity.riskLevel(),
            entity.confirmRequired(),
            entity.confirmPromptTemplate(),
            parseRecoveryRules(entity.errorRecoveryRulesJson()),
            entity.responseExtractPath(),
            entity.replyMode(),
            entity.answerPrompt(),
            entity.directReplyTemplate(),
            entity.llmModelId(),
            entity.ttsModelId(),
            entity.version(),
            entity.enabled(),
            entity.createdBy(),
            entity.createdAt(),
            entity.updatedAt(),
            slotResponses,
            parseWorkflowSteps(entity.workflowStepsJson())
        );
    }

    private String toJson(Object obj) {
        return objectMapper.writeValueAsString(obj);
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
        return parsed == null ? List.of() : parsed;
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

    private SlotWidgetConfig parseWidgetConfig(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, SlotWidgetConfig.class);
    }

    private Object parseAnyJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, Object.class);
    }

    private static String normalizeBlank(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
