package baosys.ai.infra.workflow;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetConfig;
import baosys.ai.api.module.payloads.SlotWidgetType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WidgetOptionItem;
import baosys.ai.api.module.payloads.WidgetRemoteSourceConfig;
import baosys.ai.api.module.responses.WorkflowWidgetField;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.outbound.OutboundEndpointResolver;
import baosys.ai.infra.outbound.OutboundPathGuard;
import baosys.ai.infra.outbound.OutboundStaticHeaderService;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.JsonPathExtractor;
import baosys.ai.infra.template.TargetApiExecutor;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 槽位交互小组件描述符与动态选项加载器。
 *
 * <p>支持静态枚举、静态树形选项，以及通过目标服务白名单透传当前用户 JWT 实时拉取只读 REST 数据源
 * （例如拉取系统与权限目录树）；远程拉取失败时优雅降级为静态兜底选项，绝不阻断对话流。</p>
 */
@Component
public class WidgetOptionLoader {

    private static final Logger LOG = LoggerFactory.getLogger(WidgetOptionLoader.class);
    private static final TypeReference<Map<String, Object>> OBJECT_MAP_TYPE = new TypeReference<>() {};

    private final TargetServiceRepository targetServiceRepository;
    private final TargetApiExecutor targetApiExecutor;
    private final OutboundEndpointResolver endpointResolver;
    private final OutboundStaticHeaderService staticHeaderService;
    private final ObjectMapper objectMapper;

    public WidgetOptionLoader(
        TargetServiceRepository targetServiceRepository,
        TargetApiExecutor targetApiExecutor,
        ObjectMapper objectMapper
    ) {
        this(
            targetServiceRepository,
            targetApiExecutor,
            OutboundEndpointResolver.staticOnly(),
            new OutboundStaticHeaderService(
                new AesGcmCryptoService(new AiCryptoProperties()),
                objectMapper
            ),
            objectMapper
        );
    }

    @Autowired
    public WidgetOptionLoader(
        TargetServiceRepository targetServiceRepository,
        TargetApiExecutor targetApiExecutor,
        OutboundEndpointResolver endpointResolver,
        OutboundStaticHeaderService staticHeaderService,
        ObjectMapper objectMapper
    ) {
        this.targetServiceRepository = targetServiceRepository;
        this.targetApiExecutor = targetApiExecutor;
        this.endpointResolver = endpointResolver;
        this.staticHeaderService = staticHeaderService;
        this.objectMapper = objectMapper;
    }

    /**
     * 将单个槽位定义与当前运行时值转为可供前端直接渲染的 {@link WorkflowWidgetField}。
     */
    public WorkflowWidgetField buildField(
        ApiTemplateEntity template,
        ApiTemplateSlotEntity slot,
        Object currentValue,
        String bearerToken
    ) {
        SlotWidgetConfig config = parseWidgetConfig(slot.widgetConfigJson());
        Map<String, Object> validation = parseObjectMap(slot.validationJson());
        Object defaultVal = parseAnyJson(slot.defaultValueJson());

        List<WidgetOptionItem> options = resolveOptions(template, config, validation, bearerToken);
        SlotWidgetType resolvedType = resolveWidgetType(slot, config, options);

        String placeholder = config != null && config.placeholder() != null && !config.placeholder().isBlank()
            ? config.placeholder()
            : buildDefaultPlaceholder(slot, resolvedType);
        String helpText = config != null && config.helpText() != null && !config.helpText().isBlank()
            ? config.helpText()
            : slot.promptQuestion();

        boolean allowCustom = config != null && config.allowCustomInput() != null
            ? config.allowCustomInput()
            : resolvedType == SlotWidgetType.MULTI_SELECT && options.isEmpty();

        boolean includeParentValue = config != null
            && config.remoteSource() != null
            && Boolean.TRUE.equals(config.remoteSource().includeParentValue());

        return new WorkflowWidgetField(
            slot.slotKey(),
            slot.label(),
            slot.valueType(),
            resolvedType,
            slot.required(),
            slot.sensitive(),
            placeholder,
            helpText,
            defaultVal,
            slot.sensitive() ? null : currentValue,
            options,
            validation,
            allowCustom,
            includeParentValue
        );
    }

    /**
     * 解析槽位的静态配置对象。
     */
    public SlotWidgetConfig parseWidgetConfig(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SlotWidgetConfig.class);
        } catch (RuntimeException ex) {
            LOG.debug("Failed to parse slot widget config JSON: {}", json, ex);
            return null;
        }
    }

    /**
     * 判断槽位是否允许合并进微表单卡片一次性提交。
     */
    public boolean canGroupInMiniForm(ApiTemplateSlotEntity slot) {
        SlotWidgetConfig config = parseWidgetConfig(slot.widgetConfigJson());
        if (config != null && config.groupInMiniForm() != null) {
            return config.groupInMiniForm();
        }
        // 含前置模糊查询消歧的槽位不自动混入微表单，其余常规槽位均允许合并。
        return slot.lookupConfigJson() == null || slot.lookupConfigJson().isBlank();
    }

    private List<WidgetOptionItem> resolveOptions(
        ApiTemplateEntity template,
        SlotWidgetConfig config,
        Map<String, Object> validation,
        String bearerToken
    ) {
        if (config != null && config.remoteSource() != null) {
            List<WidgetOptionItem> remote = tryLoadRemoteOptions(template, config.remoteSource(), bearerToken);
            if (!remote.isEmpty()) {
                return remote;
            }
        }
        if (config != null && config.options() != null && !config.options().isEmpty()) {
            return config.options();
        }
        if (validation.get("enumOptions") instanceof Collection<?> enumOptions && !enumOptions.isEmpty()) {
            List<WidgetOptionItem> items = new ArrayList<>(enumOptions.size());
            for (Object opt : enumOptions) {
                if (opt != null && !String.valueOf(opt).isBlank()) {
                    String val = String.valueOf(opt).trim();
                    items.add(new WidgetOptionItem(val, val));
                }
            }
            return items;
        }
        return List.of();
    }

    private List<WidgetOptionItem> tryLoadRemoteOptions(
        ApiTemplateEntity template,
        WidgetRemoteSourceConfig remoteSource,
        String bearerToken
    ) {
        if (remoteSource.path() == null || !remoteSource.path().trim().startsWith("/")) {
            return List.of();
        }
        String cleanPath = remoteSource.path().trim();
        if (cleanPath.contains("..") || cleanPath.contains("://") || cleanPath.contains("#")) {
            return List.of();
        }
        long serviceId = remoteSource.targetServiceId() != null
            ? remoteSource.targetServiceId()
            : template.targetServiceId();
        TargetServiceEntity service = targetServiceRepository.findById(serviceId).orElse(null);
        if (service == null || !service.enabled()) {
            return List.of();
        }
        TargetAuthMode authMode = template.authMode() == null
            ? service.defaultAuthMode()
            : template.authMode();
        if (authMode == TargetAuthMode.USER_JWT_PASSTHROUGH
            && (bearerToken == null || bearerToken.isBlank())) {
            return List.of();
        }

        String url = null;
        try {
            OutboundPathGuard.validateBusinessPath(
                cleanPath,
                staticHeaderService.parseAllowedPathPrefixes(service.allowedPathPrefixesJson()),
                service.serviceCode()
            );
            String baseUrl = endpointResolver.resolveBaseUrl(service).baseUrl();
            url = baseUrl + cleanPath;
            Map<String, String> staticHeaders = authMode == TargetAuthMode.STATIC_HEADER
                ? staticHeaderService.decryptHeaders(service.staticHeadersCiphertext())
                : Map.of();

            String rawJson = targetApiExecutor.fetchReadOnlyJson(
                remoteSource.httpMethod() == null ? HttpMethodType.GET : remoteSource.httpMethod(),
                url,
                authMode,
                bearerToken,
                staticHeaders,
                Math.min(service.timeoutMs(), 5000)
            );
            if (rawJson == null || rawJson.isBlank()) {
                return List.of();
            }
            String itemsPath = remoteSource.itemsPath() == null || remoteSource.itemsPath().isBlank()
                ? "$.data"
                : remoteSource.itemsPath();
            Object extracted = JsonPathExtractor.extract(objectMapper, rawJson, itemsPath);
            if (extracted == null && !"$" .equals(itemsPath)) {
                extracted = JsonPathExtractor.extract(objectMapper, rawJson, "$");
            }
            List<Map<String, Object>> rows = toRowMaps(extracted);
            return mapRowsToOptions(rows, remoteSource);
        } catch (RuntimeException ex) {
            LOG.debug("Remote widget options load failed for url={}, falling back to static options", url, ex);
            return List.of();
        }
    }

    private List<WidgetOptionItem> mapRowsToOptions(
        List<Map<String, Object>> rows,
        WidgetRemoteSourceConfig cfg
    ) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<WidgetOptionItem> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String value = resolveFieldText(row, cfg.valueField());
            if (value == null || value.isBlank()) {
                continue;
            }
            String label = resolveFieldText(row, cfg.labelField());
            if (label == null || label.isBlank()) {
                label = value;
            }
            String description = resolveFieldText(row, cfg.descriptionField());
            List<WidgetOptionItem> children = null;
            if (cfg.childrenPath() != null && !cfg.childrenPath().isBlank()) {
                Object childRaw = resolveNestedValue(row, cfg.childrenPath());
                List<Map<String, Object>> childRows = toRowMaps(childRaw);
                if (!childRows.isEmpty()) {
                    children = new ArrayList<>(childRows.size());
                    for (Map<String, Object> child : childRows) {
                        String childVal = resolveFieldText(child, cfg.childValueField());
                        if (childVal == null || childVal.isBlank()) {
                            continue;
                        }
                        String childLabel = resolveFieldText(child, cfg.childLabelField());
                        if (childLabel == null || childLabel.isBlank()) {
                            childLabel = childVal;
                        }
                        children.add(new WidgetOptionItem(childVal, childLabel, childVal, null));
                    }
                }
            }
            result.add(new WidgetOptionItem(value, label, description, children));
        }
        return result;
    }

    private static SlotWidgetType resolveWidgetType(
        ApiTemplateSlotEntity slot,
        SlotWidgetConfig config,
        List<WidgetOptionItem> options
    ) {
        if (slot.sensitive() || slot.valueType() == SlotValueType.PASSWORD) {
            return SlotWidgetType.PASSWORD;
        }
        if (config != null && config.widgetType() != null && config.widgetType() != SlotWidgetType.AUTO) {
            return config.widgetType();
        }
        boolean hasTreeChildren = options.stream()
            .anyMatch(opt -> opt.children() != null && !opt.children().isEmpty());
        return switch (slot.valueType()) {
            case PASSWORD -> SlotWidgetType.PASSWORD;
            case BOOLEAN -> SlotWidgetType.SWITCH;
            case INTEGER, NUMBER -> SlotWidgetType.NUMBER;
            case ENUM -> options.size() > 5 ? SlotWidgetType.SELECT : SlotWidgetType.RADIO;
            case STRING_ARRAY -> {
                if (hasTreeChildren) {
                    yield SlotWidgetType.TREE_SELECT;
                }
                if (!options.isEmpty() && options.size() <= 8) {
                    yield SlotWidgetType.CHECKBOX_GROUP;
                }
                yield SlotWidgetType.MULTI_SELECT;
            }
            case STRING -> {
                if (hasTreeChildren) {
                    yield SlotWidgetType.TREE_SELECT;
                }
                if (!options.isEmpty()) {
                    yield options.size() <= 5 ? SlotWidgetType.RADIO : SlotWidgetType.SELECT;
                }
                yield SlotWidgetType.TEXT;
            }
        };
    }

    private static String buildDefaultPlaceholder(ApiTemplateSlotEntity slot, SlotWidgetType type) {
        return switch (type) {
            case PASSWORD -> "请输入" + slot.label() + "（安全加密通道）";
            case RADIO, SELECT -> "请选择" + slot.label();
            case MULTI_SELECT, CHECKBOX_GROUP, TREE_SELECT -> "请选择一个或多个" + slot.label();
            case DATE -> "请选择日期 (YYYY-MM-DD)";
            case DATE_TIME -> "请选择日期时间";
            case NUMBER -> "请输入数值";
            case SWITCH -> "请切换状态";
            case AUTO, TEXT -> "请输入" + slot.label();
        };
    }

    private static List<Map<String, Object>> toRowMaps(Object source) {
        Object target = source;
        if (target instanceof Map<?, ?> map && map.get("items") instanceof List<?> items) {
            target = items;
        }
        if (!(target instanceof List<?> list)) {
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

    private static Object resolveNestedValue(Map<String, Object> row, String fieldPath) {
        if (row == null || fieldPath == null || fieldPath.isBlank()) {
            return null;
        }
        String[] parts = fieldPath.trim().split("\\.");
        Object current = row;
        for (String part : parts) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(part);
            } else {
                return null;
            }
            if (current == null) {
                return null;
            }
        }
        return current;
    }

    private static String resolveFieldText(Map<String, Object> row, String fieldPath) {
        Object val = resolveNestedValue(row, fieldPath);
        if (val == null) {
            return null;
        }
        if (val instanceof Map<?, ?> localizedMap) {
            Object zh = localizedMap.get("zh-CN");
            if (zh != null && !String.valueOf(zh).isBlank()) {
                return String.valueOf(zh).trim();
            }
            Object en = localizedMap.get("en-US");
            if (en != null && !String.valueOf(en).isBlank()) {
                return String.valueOf(en).trim();
            }
            for (Object first : localizedMap.values()) {
                if (first != null && !String.valueOf(first).isBlank()) {
                    return String.valueOf(first).trim();
                }
            }
            return null;
        }
        String text = String.valueOf(val).trim();
        return text.isEmpty() ? null : text;
    }

    private Map<String, Object> parseObjectMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, OBJECT_MAP_TYPE);
            return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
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
