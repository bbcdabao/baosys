package baosys.ai.app.services;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.api.module.responses.LookupCandidate;
import baosys.ai.api.module.responses.WorkflowStepExecutionView;
import baosys.ai.api.module.responses.WorkflowWidgetField;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.outbound.OutboundEndpointResolver;
import baosys.ai.infra.outbound.OutboundPathGuard;
import baosys.ai.infra.outbound.OutboundStaticHeaderService;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.RenderedHttpRequest;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import baosys.ai.infra.template.WorkflowStepExecutor;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.ai.infra.workflow.WidgetOptionLoader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 面向 Python LangGraph 执行面的受控业务执行服务。
 *
 * <p>所有下游子系统 REST 调用收口于此：强制校验目标服务白名单（防 SSRF）、
 * 仅在 Java 内存解封 {@code vault://tk_...} 敏感票据、原样透传用户 Bearer JWT（OBO）
 * 并落库全量脱敏审计日志。</p>
 */
@Service
public class InternalExecutorService {

    private static final Logger LOG = LoggerFactory.getLogger(InternalExecutorService.class);
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<WorkflowStepPayload>> STEP_LIST_TYPE = new TypeReference<>() {};

    private final ApiTemplateRepository templateRepository;
    private final TargetServiceRepository targetServiceRepository;
    private final SafeTemplateRenderer renderer;
    private final TargetApiExecutor targetApiExecutor;
    private final WorkflowStepExecutor stepExecutor;
    private final SensitiveSlotVault sensitiveVault;
    private final WidgetOptionLoader widgetOptionLoader;
    private final OutboundEndpointResolver endpointResolver;
    private final OutboundStaticHeaderService staticHeaderService;
    private final ObjectMapper objectMapper;

    public InternalExecutorService(
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor targetApiExecutor,
        WorkflowStepExecutor stepExecutor,
        SensitiveSlotVault sensitiveVault,
        WidgetOptionLoader widgetOptionLoader,
        ObjectMapper objectMapper
    ) {
        this(
            templateRepository,
            targetServiceRepository,
            renderer,
            targetApiExecutor,
            stepExecutor,
            sensitiveVault,
            widgetOptionLoader,
            OutboundEndpointResolver.staticOnly(),
            new OutboundStaticHeaderService(
                new AesGcmCryptoService(new AiCryptoProperties()),
                objectMapper
            ),
            objectMapper
        );
    }

    @Autowired
    public InternalExecutorService(
        ApiTemplateRepository templateRepository,
        TargetServiceRepository targetServiceRepository,
        SafeTemplateRenderer renderer,
        TargetApiExecutor targetApiExecutor,
        WorkflowStepExecutor stepExecutor,
        SensitiveSlotVault sensitiveVault,
        WidgetOptionLoader widgetOptionLoader,
        OutboundEndpointResolver endpointResolver,
        OutboundStaticHeaderService staticHeaderService,
        ObjectMapper objectMapper
    ) {
        this.templateRepository = templateRepository;
        this.targetServiceRepository = targetServiceRepository;
        this.renderer = renderer;
        this.targetApiExecutor = targetApiExecutor;
        this.stepExecutor = stepExecutor;
        this.sensitiveVault = sensitiveVault;
        this.widgetOptionLoader = widgetOptionLoader;
        this.endpointResolver = endpointResolver;
        this.staticHeaderService = staticHeaderService;
        this.objectMapper = objectMapper;
    }

    /**
     * 执行接口模板的完整单步或多步 REST 工作流，支持内存解封敏感票据与成功后即焚。
     */
    public TemplateExecutionResult executeTemplateSteps(
        TemplateExecutionCommand cmd,
        String bearerToken
    ) {
        ApiTemplateEntity template = templateRepository.findById(cmd.templateId())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_201",
                "接口模板不存在: " + cmd.templateId()
            ));
        if (!template.enabled()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_202",
                "接口模板已停用: " + template.templateCode()
            );
        }

        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(template.id());
        SensitiveSlotVault.TicketResolutionResult resolvedTickets = sensitiveVault.resolveSlotTickets(
            cmd.accountId(),
            cmd.sessionUuid(),
            cmd.slotValues(),
            false
        );
        if (resolvedTickets.hasExpiredTickets()) {
            String firstKey = resolvedTickets.expiredErrors().keySet().iterator().next();
            return new TemplateExecutionResult(
                false,
                400,
                "VAULT_TICKET_EXPIRED",
                resolvedTickets.expiredErrors().get(firstKey),
                null,
                null,
                0,
                List.of(),
                Map.of(),
                firstKey
            );
        }

        List<SafeTemplateRenderer.SlotSpec> specs = slots.stream()
            .map(this::toSlotSpec)
            .toList();
        List<WorkflowStepPayload> steps = resolveSteps(template);

        WorkflowStepExecutor.MultiStepExecutionResult result = stepExecutor.executeSteps(
            template,
            steps,
            specs,
            resolvedTickets.resolvedValues(),
            cmd.accountId(),
            cmd.conversationId(),
            bearerToken,
            cmd.llmModelUsed(),
            !cmd.isDryRun()
        );

        // 真实执行成功后立即焚毁该会话的全部敏感密码票据；若失败可能触发 409 单槽位回退故暂保留直至会话取消或过期。
        if (result.success() && !cmd.isDryRun()) {
            sensitiveVault.clearSession(cmd.accountId(), cmd.sessionUuid());
        }

        String bizCode = result.lastFailure() == null ? null : result.lastFailure().bizCode();
        return new TemplateExecutionResult(
            result.success(),
            result.lastHttpStatus(),
            bizCode,
            result.errorMessage(),
            result.finalExtractedData(),
            result.lastAuditId(),
            result.totalLatencyMs(),
            result.stepResults(),
            result.maskedSlotValues(),
            null
        );
    }

    /**
     * 通用受控单步 HTTP 执行（兼顾 Phase 4 可视化工作流 {@code http_api} 节点）。
     */
    public HttpExecutionResult executeTargetHttp(
        HttpExecutionCommand cmd,
        String bearerToken
    ) {
        TargetServiceEntity service = targetServiceRepository.findByServiceCode(cmd.targetServiceCode())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_109",
                "目标服务白名单不存在: " + cmd.targetServiceCode()
            ));
        if (!service.enabled()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_108",
                "目标服务白名单已停用: " + service.serviceCode()
            );
        }

        SensitiveSlotVault.TicketResolutionResult resolved = sensitiveVault.resolveSlotTickets(
            cmd.accountId(),
            cmd.sessionUuid(),
            cmd.slotValues(),
            cmd.isConsumeTickets()
        );
        if (resolved.hasExpiredTickets()) {
            String firstErr = resolved.expiredErrors().values().iterator().next();
            return new HttpExecutionResult(
                false,
                400,
                "VAULT_TICKET_EXPIRED",
                firstErr,
                null,
                null,
                0
            );
        }

        Set<String> sensitiveKeys = cmd.sensitiveKeys() == null ? Set.of() : Set.copyOf(cmd.sensitiveKeys());
        List<SafeTemplateRenderer.SlotSpec> specs = resolved.resolvedValues().keySet().stream()
            .map(key -> new SafeTemplateRenderer.SlotSpec(
                key,
                key,
                SlotValueType.STRING,
                false,
                Map.of(),
                null,
                sensitiveKeys.contains(key)
            ))
            .toList();

        String resolvedBaseUrl = endpointResolver.resolveBaseUrl(service).baseUrl();
        RenderedHttpRequest rendered = renderer.render(
            cmd.httpMethod() == null ? HttpMethodType.GET : cmd.httpMethod(),
            resolvedBaseUrl,
            cmd.pathTemplate(),
            cmd.queryTemplate() == null ? Map.of() : cmd.queryTemplate(),
            cmd.headersTemplate() == null ? Map.of() : cmd.headersTemplate(),
            cmd.bodyTemplate(),
            specs,
            resolved.resolvedValues()
        );
        if (!rendered.isReadyToExecute()) {
            return new HttpExecutionResult(
                false,
                400,
                "RENDER_VALIDATION_FAILED",
                "请求渲染校验未通过：" + rendered.validationErrors(),
                null,
                null,
                0
            );
        }

        OutboundPathGuard.validateResolvedUrl(
            rendered.resolvedUrl(),
            resolvedBaseUrl,
            staticHeaderService.parseAllowedPathPrefixes(service.allowedPathPrefixesJson()),
            service.serviceCode()
        );

        TargetAuthMode authMode = cmd.authMode() != null ? cmd.authMode() : service.defaultAuthMode();
        Map<String, String> staticHeaders = authMode == TargetAuthMode.STATIC_HEADER
            ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
            : Map.of();
        TargetApiExecutor.TargetExecutionResult exec = targetApiExecutor.execute(
            new TargetApiExecutor.ExecutionCommand(
                cmd.accountId(),
                cmd.conversationId(),
                null,
                cmd.actionCode() == null || cmd.actionCode().isBlank()
                    ? service.serviceCode() + ":http"
                    : cmd.actionCode(),
                service.systemCode(),
                authMode,
                bearerToken,
                staticHeaders,
                service.effectiveResponseProtocol(),
                service.successCodes(),
                service.timeoutMs(),
                cmd.responseExtractPath(),
                rendered,
                cmd.llmModelUsed(),
                null,
                null
            )
        );
        return new HttpExecutionResult(
            exec.success(),
            exec.httpStatus(),
            exec.bizCode(),
            exec.errorMessage(),
            exec.extractedResponse(),
            exec.auditId(),
            exec.latencyMs()
        );
    }

    /**
     * 为指定接口模板的槽位构建可供前端直接渲染的交互小组件字段（支持远程 REST 动态选项/权限树）。
     */
    public List<WorkflowWidgetField> loadWidgetFields(
        long templateId,
        List<String> slotKeys,
        Map<String, Object> currentValues,
        String bearerToken
    ) {
        ApiTemplateEntity template = templateRepository.findById(templateId)
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_201",
                "接口模板不存在: " + templateId
            ));
        List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(templateId);
        Set<String> filter = slotKeys == null || slotKeys.isEmpty() ? null : Set.copyOf(slotKeys);
        Map<String, Object> safeCurrent = currentValues == null ? Map.of() : currentValues;

        List<WorkflowWidgetField> fields = new ArrayList<>();
        for (ApiTemplateSlotEntity slot : slots) {
            if (filter != null && !filter.contains(slot.slotKey())) {
                continue;
            }
            Object value = slot.sensitive() ? null : safeCurrent.get(slot.slotKey());
            fields.add(widgetOptionLoader.buildField(template, slot, value, bearerToken));
        }
        return fields;
    }

    /**
     * 执行槽位关联的前置模糊查表（如根据用户名查询在线会话列表），返回候选消歧列表。
     */
    public List<LookupCandidate> executeLookup(
        LookupCommand cmd,
        String bearerToken
    ) {
        ApiTemplateEntity template = templateRepository.findById(cmd.templateId())
            .orElseThrow(() -> new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_201",
                "接口模板不存在: " + cmd.templateId()
            ));
        List<ApiTemplateSlotEntity> allSlots = templateRepository.findSlotsByTemplateId(template.id());
        ApiTemplateSlotEntity triggerSlot = allSlots.stream()
            .filter(s -> s.slotKey().equals(cmd.slotKey()))
            .findFirst()
            .orElse(null);
        if (triggerSlot == null || triggerSlot.lookupConfigJson() == null || triggerSlot.lookupConfigJson().isBlank()) {
            return List.of();
        }

        Map<String, Object> lookupCfg = parseObjectMap(triggerSlot.lookupConfigJson());
        String lookupTemplateCode = readString(lookupCfg.get("lookupTemplateCode"));
        if (lookupTemplateCode == null) {
            return List.of();
        }
        ApiTemplateEntity lookupTemplate = templateRepository.findByTemplateCode(lookupTemplateCode).orElse(null);
        if (lookupTemplate == null || !lookupTemplate.enabled()) {
            return List.of();
        }
        TargetServiceEntity service = targetServiceRepository.findById(lookupTemplate.targetServiceId()).orElse(null);
        if (service == null || !service.enabled()) {
            return List.of();
        }

        String querySlotKey = readString(lookupCfg.get("querySlotKey"));
        Map<String, Object> queryValues = new LinkedHashMap<>();
        if (querySlotKey != null && cmd.keyword() != null && !cmd.keyword().isBlank()) {
            queryValues.put(querySlotKey, cmd.keyword().trim());
        }
        List<ApiTemplateSlotEntity> lookupSlots = templateRepository.findSlotsByTemplateId(lookupTemplate.id());
        List<SafeTemplateRenderer.SlotSpec> specs = lookupSlots.stream().map(this::toSlotSpec).toList();

        String lookupBaseUrl = endpointResolver.resolveBaseUrl(service).baseUrl();
        RenderedHttpRequest rendered = renderer.render(
            lookupTemplate.httpMethod(),
            lookupBaseUrl,
            lookupTemplate.pathTemplate(),
            parseStringMap(lookupTemplate.queryTemplateJson()),
            parseStringMap(lookupTemplate.headersTemplateJson()),
            lookupTemplate.bodyTemplate(),
            specs,
            queryValues
        );
        if (!rendered.isReadyToExecute()) {
            LOG.debug("Lookup template {} not ready: {}", lookupTemplateCode, rendered.validationErrors());
            return List.of();
        }

        OutboundPathGuard.validateResolvedUrl(
            rendered.resolvedUrl(),
            lookupBaseUrl,
            staticHeaderService.parseAllowedPathPrefixes(service.allowedPathPrefixesJson()),
            service.serviceCode()
        );

        Map<String, String> lookupStaticHeaders = lookupTemplate.authMode() == TargetAuthMode.STATIC_HEADER
            ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
            : Map.of();

        TargetApiExecutor.TargetExecutionResult exec = targetApiExecutor.execute(
            new TargetApiExecutor.ExecutionCommand(
                cmd.accountId(),
                cmd.conversationId(),
                lookupTemplate.id(),
                lookupTemplate.templateCode(),
                lookupTemplate.targetSystemCode(),
                lookupTemplate.authMode(),
                bearerToken,
                lookupStaticHeaders,
                service.effectiveResponseProtocol(),
                service.successCodes(),
                service.timeoutMs(),
                lookupTemplate.responseExtractPath(),
                rendered,
                null,
                null,
                null
            )
        );
        if (!exec.success()) {
            return List.of();
        }

        List<Map<String, Object>> rows = extractRowMaps(exec.extractedResponse());
        if (rows.isEmpty()) {
            return List.of();
        }

        List<ApiTemplateSlotEntity> linkedSlots = allSlots.stream()
            .filter(s -> s.lookupConfigJson() != null
                && lookupTemplateCode.equals(readString(parseObjectMap(s.lookupConfigJson()).get("lookupTemplateCode"))))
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
        return candidates;
    }

    private List<WorkflowStepPayload> resolveSteps(ApiTemplateEntity template) {
        if (template.workflowStepsJson() != null && !template.workflowStepsJson().isBlank()) {
            try {
                List<WorkflowStepPayload> parsed = objectMapper.readValue(
                    template.workflowStepsJson(),
                    STEP_LIST_TYPE
                );
                if (parsed != null && !parsed.isEmpty()) {
                    return parsed;
                }
            } catch (RuntimeException ex) {
                LOG.warn("Failed to parse workflowStepsJson for template {}", template.templateCode(), ex);
            }
        }
        return List.of(new WorkflowStepPayload(
            "step_1",
            template.name(),
            template.targetServiceId(),
            template.httpMethod(),
            template.pathTemplate(),
            parseStringMap(template.queryTemplateJson()),
            parseStringMap(template.headersTemplateJson()),
            template.bodyTemplate(),
            template.authMode(),
            template.responseExtractPath(),
            Map.of(),
            null,
            null,
            false
        ));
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

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractRowMaps(Object extracted) {
        if (extracted == null) {
            return List.of();
        }
        Object target = extracted;
        if (target instanceof Map<?, ?> map) {
            for (String candidateKey : new String[] { "items", "records", "list", "rows", "content", "data" }) {
                Object nested = map.get(candidateKey);
                if (nested instanceof Collection<?>) {
                    target = nested;
                    break;
                }
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        if (target instanceof Collection<?> col) {
            for (Object item : col) {
                if (item instanceof Map<?, ?> rowMap) {
                    rows.add((Map<String, Object>) rowMap);
                }
            }
        } else if (target instanceof Map<?, ?> single) {
            rows.add((Map<String, Object>) single);
        }
        return rows;
    }

    private Map<String, String> parseStringMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, String> parsed = objectMapper.readValue(json, STRING_MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : parsed;
    }

    private Map<String, Object> parseObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, OBJECT_MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : parsed;
    }

    private Object parseAnyJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        return objectMapper.readValue(json, Object.class);
    }

    private static String readString(Object val) {
        if (val == null) {
            return null;
        }
        String s = String.valueOf(val).trim();
        return s.isEmpty() ? null : s;
    }

    private static String extractLeafField(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        String cleaned = path.trim();
        int idx = cleaned.lastIndexOf('.');
        return idx >= 0 ? cleaned.substring(idx + 1) : cleaned;
    }

    /**
     * 模板多步执行命令。
     */
    public record TemplateExecutionCommand(
        long accountId,
        Long conversationId,
        String sessionUuid,
        long templateId,
        Map<String, Object> slotValues,
        String llmModelUsed,
        Boolean dryRun
    ) {

        public boolean isDryRun() {
            return Boolean.TRUE.equals(dryRun);
        }
    }

    /**
     * 模板多步执行结果（绝不含敏感明文）。
     */
    public record TemplateExecutionResult(
        boolean success,
        Integer httpStatus,
        String bizCode,
        String errorMessage,
        Object extractedData,
        Long auditId,
        int latencyMs,
        List<WorkflowStepExecutionView> stepResults,
        Map<String, Object> maskedSlotValues,
        String expiredSensitiveSlotKey
    ) {}

    /**
     * 通用受控单步 HTTP 执行命令。
     */
    public record HttpExecutionCommand(
        long accountId,
        Long conversationId,
        String sessionUuid,
        String targetServiceCode,
        String actionCode,
        HttpMethodType httpMethod,
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        TargetAuthMode authMode,
        Map<String, Object> slotValues,
        List<String> sensitiveKeys,
        String responseExtractPath,
        String llmModelUsed,
        Boolean consumeTickets
    ) {

        public boolean isConsumeTickets() {
            return consumeTickets == null || consumeTickets;
        }
    }

    /**
     * 通用受控单步 HTTP 执行结果。
     */
    public record HttpExecutionResult(
        boolean success,
        Integer httpStatus,
        String bizCode,
        String errorMessage,
        Object extractedData,
        Long auditId,
        int latencyMs
    ) {}

    /**
     * 前置联动查表命令。
     */
    public record LookupCommand(
        long accountId,
        Long conversationId,
        long templateId,
        String slotKey,
        String keyword
    ) {}
}
