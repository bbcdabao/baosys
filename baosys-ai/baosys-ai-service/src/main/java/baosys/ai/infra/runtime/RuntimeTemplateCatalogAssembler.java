package baosys.ai.infra.runtime;

import baosys.ai.api.module.payloads.ErrorRecoveryRule;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.workflow.WidgetOptionLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 按当前用户 JWT 权限前置裁剪可见接口模板，并自动判定每个模板向 LangGraph 暴露的形态
 * （{@code TOOL} 或 {@code SUBGRAPH}）。
 */
@Component
public class RuntimeTemplateCatalogAssembler {

    private static final Logger LOG = LoggerFactory.getLogger(RuntimeTemplateCatalogAssembler.class);
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<ErrorRecoveryRule>> RECOVERY_LIST_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<WorkflowStepPayload>> STEP_LIST_TYPE = new TypeReference<>() {};

    private final ApiTemplateRepository templateRepository;
    private final WidgetOptionLoader widgetOptionLoader;
    private final ObjectMapper objectMapper;

    public RuntimeTemplateCatalogAssembler(
        ApiTemplateRepository templateRepository,
        WidgetOptionLoader widgetOptionLoader,
        ObjectMapper objectMapper
    ) {
        this.templateRepository = templateRepository;
        this.widgetOptionLoader = widgetOptionLoader;
        this.objectMapper = objectMapper;
    }

    /**
     * 加载当前用户有权访问的全部启用接口模板。无权模板在进入路由 LLM 前彻底隐身。
     */
    public List<RuntimeTemplatePayload> loadAuthorizedTemplates(Set<String> userPermissions) {
        if (templateRepository == null) {
            return List.of();
        }
        Set<String> perms = userPermissions == null ? Set.of() : userPermissions;
        List<ApiTemplateEntity> enabled = templateRepository.findAllEnabled();
        List<RuntimeTemplatePayload> result = new ArrayList<>();

        for (ApiTemplateEntity tpl : enabled) {
            if (!isAuthorized(tpl, perms)) {
                continue;
            }
            List<ApiTemplateSlotEntity> slots = templateRepository.findSlotsByTemplateId(tpl.id());
            result.add(toPayload(tpl, slots));
        }
        return result;
    }

    private static boolean isAuthorized(ApiTemplateEntity template, Set<String> permissions) {
        String required = template.requiredPermission();
        if (required == null || required.isBlank()) {
            return true;
        }
        return permissions.contains(required.trim());
    }

    private RuntimeTemplatePayload toPayload(
        ApiTemplateEntity tpl,
        List<ApiTemplateSlotEntity> slots
    ) {
        List<RuntimeTemplatePayload.RuntimeTemplateSlotPayload> slotPayloads = slots.stream()
            .map(this::toSlotPayload)
            .toList();

        List<RuntimeTemplatePayload.RuntimeErrorRecoveryPayload> recoveryPayloads = parseRecoveryRules(
            tpl.errorRecoveryRulesJson()
        ).stream()
            .map(r -> new RuntimeTemplatePayload.RuntimeErrorRecoveryPayload(
                r.httpStatus(),
                r.bizCode(),
                r.messageRegex(),
                r.targetSlotKey(),
                r.retryPrompt()
            ))
            .toList();

        String exposureMode = determineExposureMode(tpl, slots);
        return new RuntimeTemplatePayload(
            tpl.id(),
            tpl.templateCode(),
            tpl.name(),
            tpl.targetSystemCode(),
            tpl.intentDescription(),
            parseStringList(tpl.sampleUtterancesJson()),
            tpl.collectionStrategy() == null ? "ONE_BY_ONE" : tpl.collectionStrategy().name(),
            tpl.riskLevel() == null ? "READ" : tpl.riskLevel().name(),
            tpl.confirmRequired(),
            tpl.confirmPromptTemplate(),
            tpl.replyMode() == null ? "LLM_SUMMARY" : tpl.replyMode().name(),
            tpl.answerPrompt(),
            tpl.directReplyTemplate(),
            exposureMode,
            extractStepNames(tpl),
            slotPayloads,
            recoveryPayloads
        );
    }

    /**
     * 只读、免确认、无必填交互槽位且无敏感/查表槽位的模板直接注册为无状态 TOOL；其余注册为可中断 SUBGRAPH。
     */
    private static String determineExposureMode(
        ApiTemplateEntity tpl,
        List<ApiTemplateSlotEntity> slots
    ) {
        boolean isRead = tpl.riskLevel() == null || tpl.riskLevel() == RiskLevel.READ;
        if (!isRead || tpl.confirmRequired()) {
            return "SUBGRAPH";
        }
        for (ApiTemplateSlotEntity slot : slots) {
            if (slot.sensitive() || slot.required()) {
                return "SUBGRAPH";
            }
            if (slot.lookupConfigJson() != null && !slot.lookupConfigJson().isBlank()) {
                return "SUBGRAPH";
            }
        }
        return "TOOL";
    }

    private RuntimeTemplatePayload.RuntimeTemplateSlotPayload toSlotPayload(ApiTemplateSlotEntity slot) {
        boolean canGroup = widgetOptionLoader == null || widgetOptionLoader.canGroupInMiniForm(slot);
        return new RuntimeTemplatePayload.RuntimeTemplateSlotPayload(
            slot.slotKey(),
            slot.label(),
            slot.valueType() == null ? "STRING" : slot.valueType().name(),
            slot.required(),
            slot.askOrder(),
            slot.extractHint(),
            slot.promptQuestion(),
            parseObjectMap(slot.validationJson()),
            parseAnyJson(slot.defaultValueJson()),
            slot.sensitive(),
            slot.lookupConfigJson() != null && !slot.lookupConfigJson().isBlank(),
            slot.widgetConfigJson() == null || slot.widgetConfigJson().isBlank()
                ? null
                : parseObjectMap(slot.widgetConfigJson()),
            canGroup
        );
    }

    private List<String> extractStepNames(ApiTemplateEntity tpl) {
        if (tpl.workflowStepsJson() == null || tpl.workflowStepsJson().isBlank()) {
            return List.of();
        }
        try {
            List<WorkflowStepPayload> steps = objectMapper.readValue(tpl.workflowStepsJson(), STEP_LIST_TYPE);
            if (steps == null || steps.size() <= 1) {
                return List.of();
            }
            return steps.stream()
                .map(s -> s.name() == null || s.name().isBlank() ? s.stepKey() : s.name())
                .toList();
        } catch (RuntimeException ex) {
            LOG.debug("Failed to parse step names for template {}", tpl.templateCode(), ex);
            return List.of();
        }
    }

    private List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
            return parsed == null ? List.of() : parsed;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private List<ErrorRecoveryRule> parseRecoveryRules(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<ErrorRecoveryRule> parsed = objectMapper.readValue(json, RECOVERY_LIST_TYPE);
            return parsed == null ? List.of() : parsed;
        } catch (RuntimeException ex) {
            return List.of();
        }
    }

    private Map<String, Object> parseObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, OBJECT_MAP_TYPE);
            return parsed == null ? Collections.emptyMap() : parsed;
        } catch (RuntimeException ex) {
            return Collections.emptyMap();
        }
    }

    private Object parseAnyJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, Object.class);
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
