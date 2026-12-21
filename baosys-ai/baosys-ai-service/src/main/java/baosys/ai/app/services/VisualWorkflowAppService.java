package baosys.ai.app.services;

import baosys.ai.api.module.payloads.CreateWorkflowRequest;
import baosys.ai.api.module.payloads.DryRunWorkflowRequest;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.PublishWorkflowRequest;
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
import baosys.ai.infra.persistence.VisualWorkflowEntity;
import baosys.ai.infra.persistence.VisualWorkflowRepository;
import baosys.ai.infra.persistence.VisualWorkflowVersionEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeModelPayload;
import baosys.ai.infra.runtime.RuntimeVisualWorkflowPayload;
import baosys.ai.infra.runtime.RuntimeWorkflowDryRunPayload;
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
    private final AiRuntimeProperties runtimeProperties;
    private final AiRuntimeClient runtimeClient;
    private final WorkflowRunAppService workflowRunAppService;
    private final ObjectMapper objectMapper;

    public VisualWorkflowAppService(
        VisualWorkflowRepository repository,
        WorkflowDslValidator validator,
        ModelRoutingService modelRoutingService,
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        ObjectMapper objectMapper
    ) {
        this(
            repository,
            validator,
            modelRoutingService,
            runtimeProperties,
            runtimeClient,
            null,
            objectMapper
        );
    }

    @Autowired
    public VisualWorkflowAppService(
        VisualWorkflowRepository repository,
        WorkflowDslValidator validator,
        ModelRoutingService modelRoutingService,
        AiRuntimeProperties runtimeProperties,
        AiRuntimeClient runtimeClient,
        WorkflowRunAppService workflowRunAppService,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.validator = validator;
        this.modelRoutingService = modelRoutingService;
        this.runtimeProperties = runtimeProperties;
        this.runtimeClient = runtimeClient;
        this.workflowRunAppService = workflowRunAppService;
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
     * 在线沙箱试运行：优先调用 Python LangGraph 动态编译器逐节点执行（隔离临时 Checkpointer），
     * 若未开启 Runtime 则返回静态拓扑干跑预览。
     */
    public WorkflowDryRunResponse dryRunWorkflow(
        long accountId,
        String bearerToken,
        Set<String> permissions,
        long id,
        DryRunWorkflowRequest request
    ) {
        long startedAt = System.nanoTime();
        VisualWorkflowEntity wf = requireWorkflow(id);
        Map<String, Object> targetDsl = request.draftDslOverride() != null && !request.draftDslOverride().isEmpty()
            ? request.draftDslOverride()
            : parseMap(wf.draftDslJson());

        WorkflowValidationResponse validation = validator.validate(targetDsl, wf.exposureMode());
        if (!validation.valid()) {
            return new WorkflowDryRunResponse(
                false,
                "STATIC_VALIDATOR",
                false,
                null,
                null,
                List.of(),
                List.of(),
                "DSL 静态校验未通过：" + String.join("；", validation.errors()),
                0
            );
        }

        if (!runtimeProperties.isEnabled()) {
            WorkflowDryRunResponse preview = buildStaticDryRunPreview(
                targetDsl,
                request.userQuery().trim(),
                startedAt
            );
            recordDryRunTrace(wf, accountId, request, preview);
            return preview;
        }

        ResolvedModel primaryModel = modelRoutingService.requireModel(
            ModelType.LLM,
            request.llmModelId(),
            null
        );
        RuntimeModelPayload embeddingModel = resolveOptionalModel(ModelType.EMBEDDING);
        RuntimeModelPayload rerankModel = resolveOptionalModel(ModelType.RERANK);
        List<RuntimeVisualWorkflowPayload> authorizedFlows = loadAuthorizedPublishedCatalog(permissions, null, null);

        WorkflowDryRunResponse response = runtimeClient.dryRunWorkflow(new RuntimeWorkflowDryRunPayload(
            wf.id(),
            wf.workflowCode(),
            wf.publishedVersion() == null ? 0 : wf.publishedVersion(),
            targetDsl,
            accountId,
            permissions == null ? List.of() : permissions.stream().sorted().toList(),
            request.userQuery().trim(),
            request.inputs() == null ? Map.of() : request.inputs(),
            Boolean.TRUE.equals(request.executeHttp()),
            bearerToken == null ? "" : bearerToken,
            RuntimeModelPayload.from(primaryModel),
            null,
            embeddingModel,
            rerankModel,
            authorizedFlows
        ));
        recordDryRunTrace(wf, accountId, request, response);
        return response;
    }

    private void recordDryRunTrace(
        VisualWorkflowEntity wf,
        long accountId,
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
            request.userQuery().trim(),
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

    @SuppressWarnings("unchecked")
    private WorkflowDryRunResponse buildStaticDryRunPreview(
        Map<String, Object> dsl,
        String userQuery,
        long startedAt
    ) {
        List<WorkflowDryRunResponse.WorkflowDryRunNodeTrace> traces = new ArrayList<>();
        if (dsl.get("nodes") instanceof List<?> nodes) {
            for (Object item : nodes) {
                if (item instanceof Map<?, ?> nodeMap) {
                    String id = String.valueOf(nodeMap.get("id"));
                    String type = String.valueOf(nodeMap.get("type"));
                    String label = nodeMap.get("label") != null ? String.valueOf(nodeMap.get("label")) : type;
                    traces.add(new WorkflowDryRunResponse.WorkflowDryRunNodeTrace(
                        id,
                        type,
                        label,
                        "PREVIEW",
                        0,
                        Map.of("hint", "静态拓扑校验通过；开启 AI_RUNTIME_ENABLED=true 后可执行真实节点联调"),
                        null
                    ));
                }
            }
        }
        int elapsed = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
        return new WorkflowDryRunResponse(
            true,
            "STATIC_PREVIEW",
            false,
            "DSL 拓扑校验通过（输入：" + userQuery + "），共 " + traces.size()
                + " 个节点。开启 baosys-ai-runtime 后可执行完整动态编译调试。",
            null,
            traces,
            List.of(),
            null,
            elapsed
        );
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
