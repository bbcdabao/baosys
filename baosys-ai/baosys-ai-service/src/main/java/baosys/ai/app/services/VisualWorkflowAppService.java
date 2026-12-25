package baosys.ai.app.services;

import baosys.ai.api.module.payloads.CreateWorkflowRequest;
import baosys.ai.api.module.payloads.DryRunWorkflowRequest;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.PublishWorkflowRequest;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.RollbackWorkflowRequest;
import baosys.ai.api.module.payloads.UpdateWorkflowDraftRequest;
import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import baosys.ai.api.module.responses.WorkflowDetailResponse;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowSummaryResponse;
import baosys.ai.api.module.responses.WorkflowValidationResponse;
import baosys.ai.api.module.responses.WorkflowVersionResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.VisualWorkflowEntity;
import baosys.ai.infra.persistence.VisualWorkflowRepository;
import baosys.ai.infra.persistence.VisualWorkflowVersionEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.RuntimeModelPayload;
import baosys.ai.infra.runtime.RuntimeVisualWorkflowPayload;
import baosys.ai.infra.runtime.RuntimeWorkflowDryRunPayload;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.ai.infra.workflow.WorkflowDslValidator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 可视化 DAG 工作流编排控制面应用服务。
 *
 * <p>管理草稿编辑、静态结构校验、不可变发布快照（保障挂起会话版本锁定）、
 * 历史回滚、在线沙箱调试（Dry-Run）以及标杆可视化模板一键导入。</p>
 */
@Service
public class VisualWorkflowAppService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final VisualWorkflowRepository repository;
    private final WorkflowDslValidator validator;
    private final ModelRoutingService modelRoutingService;
    private final AiRuntimeClient runtimeClient;
    private final WorkflowRunAppService workflowRunAppService;
    private final SensitiveSlotVault sensitiveVault;
    private final ApiTemplateRepository apiTemplateRepository;
    private final ObjectMapper objectMapper;

    public VisualWorkflowAppService(
        VisualWorkflowRepository repository,
        WorkflowDslValidator validator,
        ModelRoutingService modelRoutingService,
        AiRuntimeClient runtimeClient,
        ObjectMapper objectMapper
    ) {
        this(
            repository,
            validator,
            modelRoutingService,
            runtimeClient,
            null,
            null,
            null,
            objectMapper
        );
    }

    public VisualWorkflowAppService(
        VisualWorkflowRepository repository,
        WorkflowDslValidator validator,
        ModelRoutingService modelRoutingService,
        AiRuntimeClient runtimeClient,
        WorkflowRunAppService workflowRunAppService,
        SensitiveSlotVault sensitiveVault,
        ObjectMapper objectMapper
    ) {
        this(
            repository,
            validator,
            modelRoutingService,
            runtimeClient,
            workflowRunAppService,
            sensitiveVault,
            null,
            objectMapper
        );
    }

    @Autowired
    public VisualWorkflowAppService(
        VisualWorkflowRepository repository,
        WorkflowDslValidator validator,
        ModelRoutingService modelRoutingService,
        AiRuntimeClient runtimeClient,
        WorkflowRunAppService workflowRunAppService,
        SensitiveSlotVault sensitiveVault,
        ApiTemplateRepository apiTemplateRepository,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.validator = validator;
        this.modelRoutingService = modelRoutingService;
        this.runtimeClient = runtimeClient;
        this.workflowRunAppService = workflowRunAppService;
        this.sensitiveVault = sensitiveVault;
        this.apiTemplateRepository = apiTemplateRepository;
        this.objectMapper = objectMapper;
    }

    public List<WorkflowSummaryResponse> listWorkflows(String keyword) {
        return repository.findAll(keyword).stream()
            .map(this::toSummary)
            .toList();
    }

    public WorkflowDetailResponse getWorkflow(long id) {
        return toDetail(requireWorkflow(id));
    }

    public WorkflowDetailResponse createWorkflow(long accountId, CreateWorkflowRequest request) {
        String code = request.workflowCode().trim();
        if (repository.existsByCode(code)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_501",
                "工作流编码已存在: " + code
            );
        }
        Map<String, Object> dsl = request.draftDsl() == null || request.draftDsl().isEmpty()
            ? buildStarterDsl(request.name().trim())
            : request.draftDsl();

        VisualWorkflowEntity saved = repository.insert(new VisualWorkflowEntity(
            0L,
            code,
            request.name().trim(),
            request.description() == null ? "" : request.description().trim(),
            normalizeSystemCode(request.targetSystemCode()),
            request.exposureMode() == null ? WorkflowExposureMode.AUTO : request.exposureMode(),
            objectMapper.writeValueAsString(normalizeSamples(request.sampleUtterances())),
            normalizeBlank(request.requiredPermission()),
            objectMapper.writeValueAsString(dsl),
            null,
            request.enabled() == null || request.enabled(),
            accountId,
            null,
            null
        ));
        return toDetail(saved);
    }

    public WorkflowDetailResponse updateWorkflowDraft(long id, UpdateWorkflowDraftRequest request) {
        VisualWorkflowEntity existing = requireWorkflow(id);
        Map<String, Object> dsl = request.draftDsl() == null
            ? parseMap(existing.draftDslJson())
            : request.draftDsl();

        VisualWorkflowEntity updated = repository.updateDraft(new VisualWorkflowEntity(
            existing.id(),
            existing.workflowCode(),
            request.name().trim(),
            request.description() == null ? "" : request.description().trim(),
            normalizeSystemCode(request.targetSystemCode()),
            request.exposureMode() == null ? existing.exposureMode() : request.exposureMode(),
            objectMapper.writeValueAsString(normalizeSamples(request.sampleUtterances())),
            normalizeBlank(request.requiredPermission()),
            objectMapper.writeValueAsString(dsl),
            existing.publishedVersion(),
            request.enabled() == null ? existing.enabled() : request.enabled(),
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt()
        ));
        return toDetail(updated);
    }

    public void deleteWorkflow(long id) {
        requireWorkflow(id);
        repository.deleteById(id);
    }

    public WorkflowValidationResponse validateWorkflow(long id) {
        VisualWorkflowEntity wf = requireWorkflow(id);
        return validator.validate(parseMap(wf.draftDslJson()), wf.exposureMode());
    }

    /**
     * 静态校验通过后，将当前草稿固化为不可变发布版本（版本号单调递增，避免破坏正在挂起的旧版本会话）。
     */
    @Transactional
    public WorkflowVersionResponse publishWorkflow(
        long accountId,
        long id,
        PublishWorkflowRequest request
    ) {
        VisualWorkflowEntity wf = requireWorkflow(id);
        Map<String, Object> draftDsl = parseMap(wf.draftDslJson());
        WorkflowValidationResponse validation = validator.validate(draftDsl, wf.exposureMode());
        if (!validation.valid()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_501",
                "工作流 DSL 校验未通过：" + String.join("；", validation.errors())
            );
        }

        int nextVersion = repository.findMaxVersion(id) + 1;
        repository.archivePublishedVersions(id);
        String summary = request != null && request.changeSummary() != null && !request.changeSummary().isBlank()
            ? request.changeSummary().trim()
            : "发布版本 v" + nextVersion;

        VisualWorkflowVersionEntity savedVersion = repository.insertVersion(new VisualWorkflowVersionEntity(
            0L,
            id,
            nextVersion,
            WorkflowVersionStatus.PUBLISHED,
            wf.draftDslJson(),
            summary,
            accountId,
            null
        ));
        repository.updatePublishedVersion(id, nextVersion, null);
        return toVersionResponse(savedVersion);
    }

    public List<WorkflowVersionResponse> listVersions(long id) {
        requireWorkflow(id);
        return repository.findVersionsByWorkflowId(id).stream()
            .map(this::toVersionResponse)
            .toList();
    }

    /**
     * 回滚至指定历史快照：基于目标历史版本 DSL 生成新的递增发布版本并同步回草稿，
     * 既完成立即回滚，又保持版本号单调递增不破坏进行中的旧会话。
     */
    @Transactional
    public WorkflowVersionResponse rollbackWorkflow(
        long accountId,
        long id,
        RollbackWorkflowRequest request
    ) {
        requireWorkflow(id);
        VisualWorkflowVersionEntity target = repository.findVersion(id, request.targetVersion())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_502",
                "目标历史版本不存在: v" + request.targetVersion()
            ));

        int nextVersion = repository.findMaxVersion(id) + 1;
        repository.archivePublishedVersions(id);
        String summary = request.changeSummary() != null && !request.changeSummary().isBlank()
            ? request.changeSummary().trim()
            : "从历史版本 v" + target.version() + " 回滚发布为 v" + nextVersion;

        VisualWorkflowVersionEntity rolled = repository.insertVersion(new VisualWorkflowVersionEntity(
            0L,
            id,
            nextVersion,
            WorkflowVersionStatus.PUBLISHED,
            target.dslJson(),
            summary,
            accountId,
            null
        ));
        repository.updatePublishedVersion(id, nextVersion, target.dslJson());
        return toVersionResponse(rolled);
    }

    /**
     * 在线沙箱试运行：调用 Python LangGraph 动态编译器逐节点执行（隔离临时 Checkpointer），
     * 支持遇到 {@code human_input} 中断后的多轮交互恢复，敏感密码仍强制经由 Java 保险箱票据化。
     */
    public WorkflowDryRunResponse dryRunWorkflow(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        long id,
        DryRunWorkflowRequest request
    ) {
        VisualWorkflowEntity wf = requireWorkflow(id);
        boolean resuming = request.isResumeRequest();
        String normalizedQuery = request.userQuery() == null ? "" : request.userQuery().trim();
        if (!resuming && normalizedQuery.isBlank()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_502",
                "测试输入语句不能为空"
            );
        }

        Map<String, Object> targetDsl = request.draftDslOverride() != null && !request.draftDslOverride().isEmpty()
            ? request.draftDslOverride()
            : parseMap(wf.draftDslJson());

        if (!resuming) {
            WorkflowValidationResponse validation = validator.validate(targetDsl, wf.exposureMode());
            if (!validation.valid()) {
                return new WorkflowDryRunResponse(
                    false,
                    "STATIC_VALIDATOR",
                    null,
                    false,
                    null,
                    null,
                    List.of(),
                    List.of(),
                    "DSL 静态校验未通过：" + String.join("；", validation.errors()),
                    0
                );
            }
        }

        ResolvedModel primaryModel = modelRoutingService.requireModel(
            ModelType.LLM,
            request.llmModelId(),
            null
        );
        RuntimeModelPayload fastModel = modelRoutingService.findFastLlmModel(primaryModel.id())
            .map(RuntimeModelPayload::from)
            .orElse(null);
        RuntimeModelPayload embeddingModel = resolveOptionalModel(ModelType.EMBEDDING);
        RuntimeModelPayload rerankModel = resolveOptionalModel(ModelType.RERANK);
        List<RuntimeVisualWorkflowPayload> authorizedFlows = loadAuthorizedPublishedCatalog(permissions, null, null);

        String dryRunId = resuming ? request.dryRunId().trim() : null;
        String resumeAction = resuming ? request.resumeAction().trim().toUpperCase() : null;
        String resumeSlotKey = normalizeBlank(request.resumeSlotKey());
        Map<String, Object> resumeValues = request.resumeValues() == null
            ? Map.of()
            : new LinkedHashMap<>(request.resumeValues());
        Map<String, String> sensitiveTickets = new LinkedHashMap<>();
        String primaryVaultTicket = null;
        if (resuming && request.resumeSensitiveValues() != null && !request.resumeSensitiveValues().isEmpty()) {
            if (sensitiveVault == null) {
                throw new AiBusinessException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_503_013",
                    "敏感参数保险箱未初始化"
                );
            }
            for (Map.Entry<String, String> entry : request.resumeSensitiveValues().entrySet()) {
                if (entry.getValue() != null && !entry.getValue().isBlank()) {
                    String key = entry.getKey().trim();
                    String ticket = sensitiveVault.putForTicket(accountId, dryRunId, key, entry.getValue());
                    if (ticket != null) {
                        sensitiveTickets.put(key, ticket);
                        if (primaryVaultTicket == null || key.equals(resumeSlotKey)) {
                            primaryVaultTicket = ticket;
                        }
                    }
                }
            }
        }

        WorkflowDryRunResponse response = runtimeClient.dryRunWorkflow(new RuntimeWorkflowDryRunPayload(
            wf.id(),
            wf.workflowCode(),
            wf.publishedVersion() == null ? 0 : wf.publishedVersion(),
            targetDsl,
            accountId,
            permissions == null ? List.of() : permissions.stream().sorted().toList(),
            normalizedQuery,
            request.inputs() == null ? Map.of() : request.inputs(),
            Boolean.TRUE.equals(request.executeHttp()),
            bearerToken == null ? "" : bearerToken,
            RuntimeModelPayload.from(primaryModel),
            fastModel,
            embeddingModel,
            rerankModel,
            authorizedFlows,
            dryRunId,
            resumeAction,
            request.resumeMessage(),
            resumeSlotKey,
            primaryVaultTicket,
            resumeValues,
            sensitiveTickets
        ));

        if (dryRunId != null && !response.interrupted() && sensitiveVault != null) {
            sensitiveVault.clearSession(accountId, dryRunId);
        }
        recordDryRunTrace(wf, accountId, normalizedQuery, request, response);
        return response;
    }

    private void recordDryRunTrace(
        VisualWorkflowEntity wf,
        long accountId,
        String normalizedQuery,
        DryRunWorkflowRequest request,
        WorkflowDryRunResponse response
    ) {
        if (workflowRunAppService == null) {
            return;
        }
        workflowRunAppService.recordDryRunBestEffort(
            wf.id(),
            wf.workflowCode(),
            wf.publishedVersion() == null ? 0 : wf.publishedVersion(),
            accountId,
            normalizedQuery,
            request.inputs() == null ? Map.of() : request.inputs(),
            response
        );
    }

    /**
     * 为 LangGraph 主图加载当前用户有权访问且已发布的全部可视化工作流；
     * 若会话正挂起锁定某个旧版本 {@code (lockedWorkflowId, lockedVersion)}，优先确保该不可变快照版本被精准载入！
     */
    public List<RuntimeVisualWorkflowPayload> loadAuthorizedPublishedCatalog(
        Set<String> permissions,
        Long lockedWorkflowId,
        Integer lockedVersion
    ) {
        List<VisualWorkflowEntity> authorized = repository.findAuthorizedPublished(permissions);
        List<RuntimeVisualWorkflowPayload> catalog = new ArrayList<>();

        for (VisualWorkflowEntity wf : authorized) {
            int targetVer = (lockedWorkflowId != null
                && lockedVersion != null
                && lockedWorkflowId.equals(wf.id()))
                ? lockedVersion
                : wf.publishedVersion();
            Optional<VisualWorkflowVersionEntity> verOpt = repository.findVersion(wf.id(), targetVer);
            if (verOpt.isEmpty()) {
                verOpt = repository.findVersion(wf.id(), wf.publishedVersion());
            }
            if (verOpt.isEmpty()) {
                continue;
            }
            Map<String, Object> dsl = parseMap(verOpt.get().dslJson());
            String effectiveMode = validator.resolveEffectiveExposureMode(
                wf.exposureMode(),
                validator.containsHumanInput(dsl)
            );
            catalog.add(new RuntimeVisualWorkflowPayload(
                wf.id(),
                wf.workflowCode(),
                wf.name(),
                wf.description(),
                wf.targetSystemCode(),
                effectiveMode,
                verOpt.get().version(),
                parseStringList(wf.sampleUtterancesJson()),
                dsl
            ));
        }
        return catalog;
    }

    /**
     * 一键导入 2 套企业标杆可视化工作流模板（幂等跳过已存在编码）。
     */
    @Transactional
    public List<WorkflowSummaryResponse> importPresetWorkflows(long accountId) {
        List<WorkflowSummaryResponse> imported = new ArrayList<>();

        if (!repository.existsByCode("wf_contractor_onboarding")) {
            WorkflowDetailResponse created = createWorkflow(
                accountId,
                new CreateWorkflowRequest(
                    "wf_contractor_onboarding",
                    "外包入职安全建号（知识库+密码保险箱+审批）",
                    "先检索企业 IT 安全制度确定外包账号有效期，再抽取账号信息、安全采集初始密码并二次确认后调用 Manager 建号",
                    "MGR",
                    WorkflowExposureMode.SUBGRAPH,
                    List.of("给外包新人开个测试账号", "外包入职建账号"),
                    "MGR:user:add",
                    buildContractorOnboardingPresetDsl(),
                    true
                )
            );
            publishWorkflow(accountId, created.id(), new PublishWorkflowRequest("内置标杆工作流初始发布"));
            imported.add(toSummary(requireWorkflow(created.id())));
        }

        if (!repository.existsByCode("wf_session_inspection")) {
            WorkflowDetailResponse created = createWorkflow(
                accountId,
                new CreateWorkflowRequest(
                    "wf_session_inspection",
                    "在线会话安全巡检（只读 TOOL）",
                    "查询当前 Manager 在线登录会话列表并由大模型自动总结活跃会话与异常风险",
                    "MGR",
                    WorkflowExposureMode.TOOL,
                    List.of("巡检一下在线会话安全", "帮我做个登录会话风险分析"),
                    "MGR:user:session:list",
                    buildSessionInspectionPresetDsl(),
                    true
                )
            );
            publishWorkflow(accountId, created.id(), new PublishWorkflowRequest("内置标杆工作流初始发布"));
            imported.add(toSummary(requireWorkflow(created.id())));
        }

        return imported;
    }

    /**
     * 基于已登记的 API 接口连接器一键生成标准可视化 LangGraph 工作流（幂等：已生成则直接返回）。
     */
    @Transactional
    public WorkflowDetailResponse createFromApiTemplate(
        long accountId,
        long templateId,
        boolean autoPublish
    ) {
        if (apiTemplateRepository == null) {
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_501",
                "接口模板仓储未初始化"
            );
        }
        ApiTemplateEntity template = apiTemplateRepository.findById(templateId)
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_201",
                "接口模板不存在: " + templateId
            ));

        String wfCode = buildWorkflowCodeForTemplate(template.templateCode());
        Optional<VisualWorkflowEntity> existing = repository.findAll(wfCode).stream()
            .filter(w -> wfCode.equals(w.workflowCode()))
            .findFirst();
        if (existing.isPresent()) {
            return toDetail(existing.get());
        }

        List<ApiTemplateSlotEntity> slots = apiTemplateRepository.findSlotsByTemplateId(template.id());
        Map<String, Object> generatedDsl = buildDslFromApiTemplate(template, slots);
        boolean hasInteraction = validator.containsHumanInput(generatedDsl);
        WorkflowExposureMode exposureMode = hasInteraction
            ? WorkflowExposureMode.SUBGRAPH
            : WorkflowExposureMode.TOOL;

        WorkflowDetailResponse created = createWorkflow(
            accountId,
            new CreateWorkflowRequest(
                wfCode,
                template.name(),
                template.intentDescription(),
                template.targetSystemCode(),
                exposureMode,
                parseStringList(template.sampleUtterancesJson()),
                template.requiredPermission(),
                generatedDsl,
                template.enabled()
            )
        );
        if (autoPublish) {
            publishWorkflow(accountId, created.id(), new PublishWorkflowRequest("由接口模板一键生成并发布"));
            return getWorkflow(created.id());
        }
        return created;
    }

    private static String buildWorkflowCodeForTemplate(String templateCode) {
        String base = "wf_tpl_" + templateCode.trim().replaceAll("[^A-Za-z0-9_]", "_");
        return base.length() <= 64 ? base : base.substring(0, 64);
    }

    private static Map<String, Object> buildDslFromApiTemplate(
        ApiTemplateEntity template,
        List<ApiTemplateSlotEntity> slots
    ) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Map<String, Object>> edges = new ArrayList<>();
        int cursorX = 60;
        int centerY = 180;
        int edgeSeq = 1;

        nodes.add(Map.of(
            "id", "n_start",
            "type", "start",
            "label", "对话入口",
            "position", Map.of("x", cursorX, "y", centerY),
            "config", Map.of()
        ));
        String prevNodeId = "n_start";
        cursorX += 270;

        List<ApiTemplateSlotEntity> nonSensitiveSlots = slots.stream()
            .filter(s -> !s.sensitive())
            .toList();
        boolean needsHumanForm = slots.stream().anyMatch(s -> s.required() || s.sensitive());
        Map<String, Object> slotMappings = new LinkedHashMap<>();

        if (!nonSensitiveSlots.isEmpty()) {
            List<String> outputFields = nonSensitiveSlots.stream()
                .map(ApiTemplateSlotEntity::slotKey)
                .toList();
            StringBuilder schemaHint = new StringBuilder("{");
            for (int i = 0; i < nonSensitiveSlots.size(); i++) {
                ApiTemplateSlotEntity s = nonSensitiveSlots.get(i);
                if (i > 0) {
                    schemaHint.append(", ");
                }
                schemaHint.append('"').append(s.slotKey()).append("\": \"")
                    .append(s.label()).append('"');
            }
            schemaHint.append('}');

            Map<String, Object> extractCfg = new LinkedHashMap<>();
            extractCfg.put("modelRole", "FAST");
            extractCfg.put("jsonMode", true);
            extractCfg.put("outputFields", outputFields);
            extractCfg.put(
                "prompt",
                "请从用户输入中提取以下参数 JSON（未提及的字段设为 null，严禁编造）："
                    + schemaHint + "\n用户输入：{{n_start.userQuery}}"
            );
            nodes.add(Map.of(
                "id", "n_extract",
                "type", "llm",
                "label", "提取已有参数",
                "position", Map.of("x", cursorX, "y", centerY),
                "config", extractCfg
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_extract"));
            prevNodeId = "n_extract";
            cursorX += 270;
            for (ApiTemplateSlotEntity s : nonSensitiveSlots) {
                slotMappings.put(s.slotKey(), "{{n_extract." + s.slotKey() + "}}");
            }
        }

        if (needsHumanForm) {
            List<String> slotKeys = slots.stream().map(ApiTemplateSlotEntity::slotKey).toList();
            Map<String, Object> prefillMappings = new LinkedHashMap<>();
            for (ApiTemplateSlotEntity s : nonSensitiveSlots) {
                prefillMappings.put(s.slotKey(), "{{n_extract." + s.slotKey() + "}}");
            }
            Map<String, Object> formCfg = new LinkedHashMap<>();
            formCfg.put("widgetType", "MINI_FORM");
            formCfg.put("templateId", template.id());
            formCfg.put("label", "补全「" + template.name() + "」参数");
            formCfg.put("prompt", "请核对并补全执行「" + template.name() + "」所需参数：");
            formCfg.put("slotKeys", slotKeys);
            formCfg.put("prefillMappings", prefillMappings);

            nodes.add(Map.of(
                "id", "n_form",
                "type", "human_input",
                "label", "参数采集微表单",
                "position", Map.of("x", cursorX, "y", centerY),
                "config", formCfg
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_form"));
            prevNodeId = "n_form";
            cursorX += 270;

            for (ApiTemplateSlotEntity s : slots) {
                slotMappings.put(s.slotKey(), "{{n_form." + s.slotKey() + "}}");
            }
        }

        boolean confirmRequired = template.confirmRequired()
            || template.riskLevel() == RiskLevel.DANGEROUS;
        if (confirmRequired) {
            String confirmPrompt = template.confirmPromptTemplate() != null
                && !template.confirmPromptTemplate().isBlank()
                ? template.confirmPromptTemplate()
                : "即将执行「" + template.name() + "」，请核对上方参数，确认执行吗？";
            nodes.add(Map.of(
                "id", "n_confirm",
                "type", "human_input",
                "label", "执行前二次确认",
                "position", Map.of("x", cursorX, "y", centerY),
                "config", Map.of(
                    "widgetType", "CONFIRM_CARD",
                    "riskLevel", template.riskLevel() == null ? "WRITE" : template.riskLevel().name(),
                    "promptTemplate", confirmPrompt
                )
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_confirm"));
            cursorX += 270;

            nodes.add(Map.of(
                "id", "n_branch",
                "type", "condition",
                "label", "是否确认执行",
                "position", Map.of("x", cursorX, "y", centerY),
                "config", Map.of()
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", "n_confirm", "target", "n_branch"));
            prevNodeId = "n_branch";
            cursorX += 270;

            nodes.add(Map.of(
                "id", "n_end_cancel",
                "type", "end",
                "label", "取消收尾",
                "position", Map.of("x", cursorX, "y", centerY + 170),
                "config", Map.of("replyTemplate", "已取消「" + template.name() + "」操作，未产生任何数据变更。")
            ));
            edges.add(Map.of(
                "id", "e_" + (edgeSeq++),
                "source", "n_branch",
                "target", "n_end_cancel",
                "isDefault", true,
                "label", "取消"
            ));
        }

        Map<String, Object> apiCfg = new LinkedHashMap<>();
        apiCfg.put("apiTemplateId", template.id());
        apiCfg.put("apiTemplateCode", template.templateCode());
        apiCfg.put("method", template.httpMethod() == null ? "GET" : template.httpMethod().name());
        apiCfg.put("path", template.pathTemplate());
        apiCfg.put("slotMappings", slotMappings);

        int apiY = confirmRequired ? centerY - 60 : centerY;
        nodes.add(Map.of(
            "id", "n_api",
            "type", "http_api",
            "label", "调用 " + template.name(),
            "position", Map.of("x", cursorX, "y", apiY),
            "config", apiCfg
        ));
        if (confirmRequired) {
            edges.add(Map.of(
                "id", "e_" + (edgeSeq++),
                "source", prevNodeId,
                "target", "n_api",
                "condition", "{{n_confirm.approved}} == true",
                "label", "已确认"
            ));
        } else {
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_api"));
        }
        prevNodeId = "n_api";
        cursorX += 270;

        if (template.replyMode() == ReplyMode.DIRECT_TEMPLATE
            && template.directReplyTemplate() != null
            && !template.directReplyTemplate().isBlank()) {
            nodes.add(Map.of(
                "id", "n_end",
                "type", "end",
                "label", "输出结果",
                "position", Map.of("x", cursorX, "y", apiY),
                "config", Map.of("replyTemplate", template.directReplyTemplate())
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_end"));
        } else {
            String answerPrompt = template.answerPrompt() != null && !template.answerPrompt().isBlank()
                ? template.answerPrompt()
                : "请根据接口返回数据，用清晰简洁的中文向用户汇报「" + template.name() + "」的执行结果：";
            nodes.add(Map.of(
                "id", "n_summary",
                "type", "llm",
                "label", "结果整理回复",
                "position", Map.of("x", cursorX, "y", apiY),
                "config", Map.of(
                    "modelRole", "DEFAULT",
                    "jsonMode", false,
                    "streamToUser", true,
                    "prompt", answerPrompt
                        + "\n执行状态：success={{n_api.success}}, httpStatus={{n_api.httpStatus}}, "
                        + "error={{n_api.errorMessage}}\n返回数据：{{n_api.data}}"
                )
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", prevNodeId, "target", "n_summary"));
            cursorX += 270;

            nodes.add(Map.of(
                "id", "n_end",
                "type", "end",
                "label", "结束回复",
                "position", Map.of("x", cursorX, "y", apiY),
                "config", Map.of("replyTemplate", "{{n_summary.text}}")
            ));
            edges.add(Map.of("id", "e_" + (edgeSeq++), "source", "n_summary", "target", "n_end"));
        }

        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("schemaVersion", "1.0");
        dsl.put("settings", Map.of("recursionLimit", 25, "timeoutSeconds", 120));
        dsl.put("nodes", nodes);
        dsl.put("edges", edges);
        return dsl;
    }

    private static Map<String, Object> buildStarterDsl(String name) {
        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("schemaVersion", "1.0");
        dsl.put("settings", Map.of("recursionLimit", 25, "timeoutSeconds", 120));
        dsl.put("nodes", List.of(
            Map.of(
                "id", "n_start",
                "type", "start",
                "label", "开始",
                "position", Map.of("x", 80, "y", 180),
                "config", Map.of()
            ),
            Map.of(
                "id", "n_llm",
                "type", "llm",
                "label", "大模型处理",
                "position", Map.of("x", 360, "y", 180),
                "config", Map.of(
                    "modelRole", "DEFAULT",
                    "jsonMode", false,
                    "prompt", "请围绕「" + name + "」处理用户请求：{{n_start.userQuery}}"
                )
            ),
            Map.of(
                "id", "n_end",
                "type", "end",
                "label", "结束回复",
                "position", Map.of("x", 660, "y", 180),
                "config", Map.of("replyTemplate", "{{n_llm.text}}")
            )
        ));
        dsl.put("edges", List.of(
            Map.of("id", "e_1", "source", "n_start", "target", "n_llm"),
            Map.of("id", "e_2", "source", "n_llm", "target", "n_end")
        ));
        return dsl;
    }

    private static Map<String, Object> buildContractorOnboardingPresetDsl() {
        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("schemaVersion", "1.0");
        dsl.put("settings", Map.of("recursionLimit", 25, "timeoutSeconds", 120));
        dsl.put("nodes", List.of(
            Map.of("id", "n_start", "type", "start", "label", "语音/文本入口",
                "position", Map.of("x", 60, "y", 200), "config", Map.of()),
            Map.of("id", "n_kb_rule", "type", "knowledge_retrieval", "label", "检索账号安全制度",
                "position", Map.of("x", 280, "y", 200),
                "config", Map.of(
                    "knowledgeBaseIds", List.of(),
                    "queryTemplate", "{{n_start.userQuery}} 外包 账号有效期 安全规范",
                    "topK", 3,
                    "useRerank", true
                )),
            Map.of("id", "n_extract", "type", "llm", "label", "抽取账号与有效期",
                "position", Map.of("x", 520, "y", 200),
                "config", Map.of(
                    "modelRole", "FAST",
                    "jsonMode", true,
                    "prompt", "参考企业制度：{{n_kb_rule.context}}\n请从用户输入提取 JSON：{\"username\": string, \"displayName\": string, \"expireDays\": number}。\n用户输入：{{n_start.userQuery}}"
                )),
            Map.of("id", "n_pwd", "type", "human_input", "label", "安全密码保险箱",
                "position", Map.of("x", 760, "y", 200),
                "config", Map.of(
                    "widgetType", "PASSWORD",
                    "slotKey", "initialPassword",
                    "label", "初始强密码",
                    "sensitive", true,
                    "prompt", "请在下方安全密码框输入为 {{n_extract.username}} 设置的初始密码"
                )),
            Map.of("id", "n_confirm", "type", "human_input", "label", "高危写操作确认卡",
                "position", Map.of("x", 1000, "y", 200),
                "config", Map.of(
                    "widgetType", "CONFIRM_CARD",
                    "riskLevel", "WRITE",
                    "promptTemplate", "即将创建外包账号 {{n_extract.username}}（显示名：{{n_extract.displayName}}，建议有效期 {{n_extract.expireDays}} 天），确认执行吗？"
                )),
            Map.of("id", "n_branch", "type", "condition", "label", "是否确认执行",
                "position", Map.of("x", 1240, "y", 200), "config", Map.of()),
            Map.of("id", "n_create_api", "type", "http_api", "label", "调用 Manager 建号",
                "position", Map.of("x", 1480, "y", 120),
                "config", Map.of(
                    "targetServiceCode", "MGR",
                    "method", "POST",
                    "path", "/api/baosys-manager/v1/users",
                    "sensitiveKeys", List.of("password"),
                    "bodyTemplate", Map.of(
                        "name", "{{n_extract.username}}",
                        "displayName", "{{n_extract.displayName}}",
                        "password", "{{n_pwd.vaultTicket}}"
                    )
                )),
            Map.of("id", "n_end_ok", "type", "end", "label", "播报创建成功",
                "position", Map.of("x", 1740, "y", 120),
                "config", Map.of(
                    "replyTemplate", "外包账号 {{n_extract.username}} 已创建完成，初始密码已从安全保险箱即时销毁！"
                )),
            Map.of("id", "n_end_cancel", "type", "end", "label", "取消收尾",
                "position", Map.of("x", 1480, "y", 300),
                "config", Map.of("replyTemplate", "已取消外包建号流程，未产生任何数据变更。"))
        ));
        dsl.put("edges", List.of(
            Map.of("id", "e1", "source", "n_start", "target", "n_kb_rule"),
            Map.of("id", "e2", "source", "n_kb_rule", "target", "n_extract"),
            Map.of("id", "e3", "source", "n_extract", "target", "n_pwd"),
            Map.of("id", "e4", "source", "n_pwd", "target", "n_confirm"),
            Map.of("id", "e5", "source", "n_confirm", "target", "n_branch"),
            Map.of("id", "e6", "source", "n_branch", "target", "n_create_api",
                "condition", "{{n_confirm.approved}} == true", "label", "已确认"),
            Map.of("id", "e7", "source", "n_branch", "target", "n_end_cancel",
                "isDefault", true, "label", "已取消"),
            Map.of("id", "e8", "source", "n_create_api", "target", "n_end_ok")
        ));
        return dsl;
    }

    private static Map<String, Object> buildSessionInspectionPresetDsl() {
        Map<String, Object> dsl = new LinkedHashMap<>();
        dsl.put("schemaVersion", "1.0");
        dsl.put("settings", Map.of("recursionLimit", 20, "timeoutSeconds", 60));
        dsl.put("nodes", List.of(
            Map.of("id", "n_start", "type", "start", "label", "巡检入口",
                "position", Map.of("x", 80, "y", 180), "config", Map.of()),
            Map.of("id", "n_list_sessions", "type", "http_api", "label", "查询在线会话",
                "position", Map.of("x", 340, "y", 180),
                "config", Map.of(
                    "targetServiceCode", "MGR",
                    "method", "GET",
                    "path", "/api/baosys-manager/v1/sessions",
                    "responseExtractPath", "data"
                )),
            Map.of("id", "n_summary", "type", "llm", "label", "AI 安全巡检总结",
                "position", Map.of("x", 640, "y", 180),
                "config", Map.of(
                    "modelRole", "DEFAULT",
                    "jsonMode", false,
                    "prompt", "请根据当前在线会话数据，用简洁中文总结在线人数、活跃账号以及是否存在同一账号多端异常登录：\n{{n_list_sessions.data}}"
                )),
            Map.of("id", "n_end", "type", "end", "label", "输出巡检结论",
                "position", Map.of("x", 940, "y", 180),
                "config", Map.of("replyTemplate", "{{n_summary.text}}"))
        ));
        dsl.put("edges", List.of(
            Map.of("id", "e1", "source", "n_start", "target", "n_list_sessions"),
            Map.of("id", "e2", "source", "n_list_sessions", "target", "n_summary"),
            Map.of("id", "e3", "source", "n_summary", "target", "n_end")
        ));
        return dsl;
    }

    private VisualWorkflowEntity requireWorkflow(long id) {
        return repository.findById(id)
            .orElseThrow(() -> new AiBusinessException(HttpStatus.NOT_FOUND, "AI_404_501", "可视化工作流不存在"));
    }

    private RuntimeModelPayload resolveOptionalModel(ModelType type) {
        return modelRoutingService.findModel(type, null, null)
            .map(RuntimeModelPayload::from)
            .orElse(null);
    }

    private WorkflowSummaryResponse toSummary(VisualWorkflowEntity e) {
        Map<String, Object> dsl = parseMap(e.draftDslJson());
        String effectiveMode = validator.resolveEffectiveExposureMode(
            e.exposureMode(),
            validator.containsHumanInput(dsl)
        );
        return new WorkflowSummaryResponse(
            e.id(),
            e.workflowCode(),
            e.name(),
            e.description(),
            e.targetSystemCode(),
            e.exposureMode(),
            effectiveMode,
            parseStringList(e.sampleUtterancesJson()),
            e.requiredPermission(),
            e.publishedVersion(),
            validator.countNodes(dsl),
            e.enabled(),
            e.createdBy(),
            e.createdAt(),
            e.updatedAt()
        );
    }

    private WorkflowDetailResponse toDetail(VisualWorkflowEntity e) {
        Map<String, Object> dsl = parseMap(e.draftDslJson());
        String effectiveMode = validator.resolveEffectiveExposureMode(
            e.exposureMode(),
            validator.containsHumanInput(dsl)
        );
        return new WorkflowDetailResponse(
            e.id(),
            e.workflowCode(),
            e.name(),
            e.description(),
            e.targetSystemCode(),
            e.exposureMode(),
            effectiveMode,
            parseStringList(e.sampleUtterancesJson()),
            e.requiredPermission(),
            dsl,
            e.publishedVersion(),
            e.enabled(),
            e.createdBy(),
            e.createdAt(),
            e.updatedAt()
        );
    }

    private WorkflowVersionResponse toVersionResponse(VisualWorkflowVersionEntity v) {
        return new WorkflowVersionResponse(
            v.id(),
            v.workflowId(),
            v.version(),
            v.status(),
            parseMap(v.dslJson()),
            v.changeSummary(),
            v.publishedBy(),
            v.publishedAt()
        );
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : parsed;
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
        return parsed == null ? List.of() : parsed;
    }

    private static List<String> normalizeSamples(List<String> samples) {
        if (samples == null) {
            return List.of();
        }
        return samples.stream()
            .filter(s -> s != null && !s.isBlank())
            .map(String::trim)
            .distinct()
            .toList();
    }

    private static String normalizeSystemCode(String code) {
        return code == null || code.isBlank() ? "AI" : code.trim().toUpperCase();
    }

    private static String normalizeBlank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
