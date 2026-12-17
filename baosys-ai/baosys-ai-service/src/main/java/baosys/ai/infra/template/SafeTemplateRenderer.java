package baosys.ai.infra.template;

import baosys.ai.api.module.payloads.ErrorRecoveryRule;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TemplateSlotPayload;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.app.error.AiBusinessException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 纯数据占位符安全模板校验与渲染器（禁止 SpEL/脚本执行，彻底防模板注入、JSON 注入与路径穿越）。
 */
@Component
public class SafeTemplateRenderer {

    public static final String MASKED_VALUE = "******";

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    private static final Pattern QUOTED_PLACEHOLDER_PATTERN =
        Pattern.compile("\"\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}\"");
    private static final Pattern VAR_NAME_PATTERN = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*$");

    private final ObjectMapper objectMapper;

    public SafeTemplateRenderer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 在模板保存阶段执行静态完整性与安全校验。
     */
    public void validateTemplateDefinition(
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        List<TemplateSlotPayload> slots,
        List<ErrorRecoveryRule> recoveryRules
    ) {
        validateWorkflowDefinition(
            pathTemplate,
            queryTemplate,
            headersTemplate,
            bodyTemplate,
            slots,
            recoveryRules,
            List.of()
        );
    }

    /**
     * 在模板保存阶段执行静态完整性与安全校验（同时支持单接口模式与多 RESTful 接口工作流步骤）。
     */
    public void validateWorkflowDefinition(
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        List<TemplateSlotPayload> slots,
        List<ErrorRecoveryRule> recoveryRules,
        List<WorkflowStepPayload> workflowSteps
    ) {
        Set<String> definedSlots = new HashSet<>();
        if (slots != null) {
            for (TemplateSlotPayload slot : slots) {
                if (!definedSlots.add(slot.slotKey())) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_REQUEST,
                        "AI_400_101",
                        "存在重复的槽位键: " + slot.slotKey()
                    );
                }
                validateSlotWidgetConfig(slot);
            }
        }

        if (workflowSteps == null || workflowSteps.isEmpty()) {
            validateSingleRequestTemplates(
                pathTemplate,
                queryTemplate,
                headersTemplate,
                bodyTemplate,
                definedSlots,
                null
            );
        } else {
            validatePathTemplate(pathTemplate);
            validateHeadersTemplate(headersTemplate);

            Set<String> stepKeys = new HashSet<>();
            Set<String> availableVars = new HashSet<>(definedSlots);
            for (WorkflowStepPayload step : workflowSteps) {
                if (!stepKeys.add(step.stepKey())) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_REQUEST,
                        "AI_400_111",
                        "工作流中存在重复的步骤标识: " + step.stepKey()
                    );
                }
                if (step.conditionSlotKey() != null
                    && !step.conditionSlotKey().isBlank()
                    && !availableVars.contains(step.conditionSlotKey().trim())) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_REQUEST,
                        "AI_400_112",
                        "步骤 " + step.stepKey() + " 的条件引用了未定义变量: " + step.conditionSlotKey()
                    );
                }
                validateSingleRequestTemplates(
                    step.pathTemplate(),
                    step.queryTemplate(),
                    step.headersTemplate(),
                    step.bodyTemplate(),
                    availableVars,
                    step.stepKey()
                );
                if (step.outputMappings() != null) {
                    for (Map.Entry<String, String> mapping : step.outputMappings().entrySet()) {
                        String varName = mapping.getKey() == null ? "" : mapping.getKey().trim();
                        if (!VAR_NAME_PATTERN.matcher(varName).matches()) {
                            throw new AiBusinessException(
                                HttpStatus.BAD_REQUEST,
                                "AI_400_113",
                                "步骤 " + step.stepKey() + " 的输出变量名不合法: " + mapping.getKey()
                            );
                        }
                        if (mapping.getValue() == null || mapping.getValue().isBlank()) {
                            throw new AiBusinessException(
                                HttpStatus.BAD_REQUEST,
                                "AI_400_113",
                                "步骤 " + step.stepKey() + " 的输出映射路径不能为空: " + varName
                            );
                        }
                        availableVars.add(varName);
                    }
                }
            }
        }

        if (recoveryRules != null) {
            for (ErrorRecoveryRule rule : recoveryRules) {
                if (!definedSlots.contains(rule.targetSlotKey())) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_REQUEST,
                        "AI_400_103",
                        "错误恢复规则引用了未定义的槽位: " + rule.targetSlotKey()
                    );
                }
                if (rule.messageRegex() != null && !rule.messageRegex().isBlank()) {
                    try {
                        Pattern.compile(rule.messageRegex());
                    } catch (RuntimeException ex) {
                        throw new AiBusinessException(
                            HttpStatus.BAD_REQUEST,
                            "AI_400_104",
                            "错误恢复规则中的正则表达式不合法: " + rule.messageRegex()
                        );
                    }
                }
            }
        }
    }

    private void validateSlotWidgetConfig(TemplateSlotPayload slot) {
        if (slot.widgetConfig() == null || slot.widgetConfig().remoteSource() == null) {
            return;
        }
        String remotePath = slot.widgetConfig().remoteSource().path();
        if (remotePath != null && !remotePath.isBlank()) {
            validatePathTemplate(remotePath);
        }
    }

    private void validateSingleRequestTemplates(
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        Set<String> allowedVars,
        String stepKey
    ) {
        validatePathTemplate(pathTemplate);
        validateHeadersTemplate(headersTemplate);

        Set<String> referenced = new HashSet<>();
        collectPlaceholders(pathTemplate, referenced);
        if (queryTemplate != null) {
            for (String value : queryTemplate.values()) {
                collectPlaceholders(value, referenced);
            }
        }
        if (headersTemplate != null) {
            for (String value : headersTemplate.values()) {
                collectPlaceholders(value, referenced);
            }
        }
        collectPlaceholders(bodyTemplate, referenced);

        for (String key : referenced) {
            if (!allowedVars.contains(key)) {
                String prefix = stepKey == null ? "请求模板" : "工作流步骤 " + stepKey + " ";
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_102",
                    prefix + "引用了未定义的槽位或上游输出变量: {{" + key + "}}"
                );
            }
        }
    }

    /**
     * 结合目标服务白名单基址与用户槽位参数，生成真实 HTTP 请求与脱敏预览。
     */
    public RenderedHttpRequest render(
        HttpMethodType method,
        String targetBaseUrl,
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        List<SlotSpec> slots,
        Map<String, Object> rawSlotValues
    ) {
        return renderWithExtraVariables(
            method,
            targetBaseUrl,
            pathTemplate,
            queryTemplate,
            headersTemplate,
            bodyTemplate,
            slots,
            rawSlotValues,
            Collections.emptyMap()
        );
    }

    /**
     * 结合目标服务白名单基址、用户槽位参数与前序工作流步骤产出的上下文变量，生成真实 HTTP 请求与脱敏预览。
     */
    public RenderedHttpRequest renderWithExtraVariables(
        HttpMethodType method,
        String targetBaseUrl,
        String pathTemplate,
        Map<String, String> queryTemplate,
        Map<String, String> headersTemplate,
        String bodyTemplate,
        List<SlotSpec> slots,
        Map<String, Object> rawSlotValues,
        Map<String, Object> extraVariables
    ) {
        Map<String, Object> input = rawSlotValues == null ? Collections.emptyMap() : rawSlotValues;
        Map<String, Object> resolvedValues = new LinkedHashMap<>();
        Map<String, Object> maskedValues = new LinkedHashMap<>();
        List<String> missingRequired = new ArrayList<>();
        Map<String, String> validationErrors = new LinkedHashMap<>();

        for (SlotSpec slot : slots) {
            Object raw = input.get(slot.slotKey());
            if (isEmptyValue(raw) && !isEmptyValue(slot.defaultValue())) {
                raw = slot.defaultValue();
            }
            if (isEmptyValue(raw)) {
                if (slot.required()) {
                    missingRequired.add(slot.slotKey());
                }
                continue;
            }
            CoercedValue coerced = coerceAndValidate(slot, raw);
            if (coerced.error() != null) {
                validationErrors.put(slot.slotKey(), coerced.error());
            } else {
                resolvedValues.put(slot.slotKey(), coerced.value());
                maskedValues.put(slot.slotKey(), slot.sensitive() ? MASKED_VALUE : coerced.value());
            }
        }

        if (extraVariables != null && !extraVariables.isEmpty()) {
            for (Map.Entry<String, Object> entry : extraVariables.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    resolvedValues.putIfAbsent(entry.getKey(), entry.getValue());
                    maskedValues.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
        }

        String renderedPath = renderPath(pathTemplate, resolvedValues, false, validationErrors);
        String maskedPath = renderPath(pathTemplate, maskedValues, true, null);

        String queryString = renderQuery(queryTemplate, resolvedValues);
        String maskedQueryString = renderQuery(queryTemplate, maskedValues);

        String normalizedBase = targetBaseUrl.endsWith("/")
            ? targetBaseUrl.substring(0, targetBaseUrl.length() - 1)
            : targetBaseUrl;
        String resolvedUrl = normalizedBase + renderedPath + queryString;
        String maskedUrl = normalizedBase + maskedPath + maskedQueryString;

        Map<String, String> headers = renderHeaders(headersTemplate, resolvedValues);
        Map<String, String> maskedHeaders = renderHeaders(headersTemplate, maskedValues);

        String body = null;
        String maskedBody = null;
        if (bodyTemplate != null && !bodyTemplate.isBlank()) {
            body = renderBody(bodyTemplate, resolvedValues);
            maskedBody = renderBody(bodyTemplate, maskedValues);
            if (missingRequired.isEmpty() && validationErrors.isEmpty()) {
                try {
                    objectMapper.readTree(body);
                } catch (RuntimeException ex) {
                    validationErrors.put("_body", "渲染后的请求体不是合法的 JSON: " + ex.getMessage());
                }
            }
        }

        return new RenderedHttpRequest(
            method,
            resolvedUrl,
            maskedUrl,
            headers,
            maskedHeaders,
            body,
            maskedBody,
            maskedValues,
            missingRequired,
            validationErrors
        );
    }

    private void validatePathTemplate(String pathTemplate) {
        if (pathTemplate == null || pathTemplate.isBlank()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_105", "请求路径模板不能为空");
        }
        String trimmed = pathTemplate.trim();
        if (!trimmed.startsWith("/")) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                "请求路径模板必须以 / 开头"
            );
        }
        if (trimmed.contains("..") || trimmed.contains("://") || trimmed.contains("?") || trimmed.contains("#")) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                "请求路径模板不允许包含 ..、协议前缀、查询串(?)或片段(#)"
            );
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_105",
                    "请求路径模板不允许包含空白字符"
                );
            }
        }
    }

    private void validateHeadersTemplate(Map<String, String> headersTemplate) {
        if (headersTemplate == null) {
            return;
        }
        for (String key : headersTemplate.keySet()) {
            if (key == null || key.isBlank()) {
                throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_106", "请求头名称不能为空");
            }
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(key.trim())) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_106",
                    "禁止在 headersTemplate 中手动覆盖 Authorization，请通过认证模式控制"
                );
            }
        }
    }

    private static void collectPlaceholders(String template, Set<String> target) {
        if (template == null || template.isBlank()) {
            return;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        while (matcher.find()) {
            target.add(matcher.group(1));
        }
    }

    private String renderPath(
        String pathTemplate,
        Map<String, Object> values,
        boolean allowMissingPlaceholder,
        Map<String, String> validationErrors
    ) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(pathTemplate);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object value = values.get(key);
            if (value == null) {
                matcher.appendReplacement(
                    sb,
                    Matcher.quoteReplacement(allowMissingPlaceholder ? "{{" + key + "}}" : "")
                );
                continue;
            }
            String str = String.valueOf(value);
            if (!allowMissingPlaceholder
                && (str.contains("..") || str.contains("/") || str.contains("\\")
                    || str.contains("\r") || str.contains("\n") || str.indexOf('\0') >= 0)) {
                if (validationErrors != null) {
                    validationErrors.put(key, "路径参数包含非法路径字符");
                }
                matcher.appendReplacement(sb, "");
                continue;
            }
            String encoded = encodePathSegment(str);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(encoded));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private String renderQuery(Map<String, String> queryTemplate, Map<String, Object> values) {
        if (queryTemplate == null || queryTemplate.isEmpty()) {
            return "";
        }
        List<String> pairs = new ArrayList<>();
        for (Map.Entry<String, String> entry : queryTemplate.entrySet()) {
            String paramName = entry.getKey();
            String expr = entry.getValue();
            if (paramName == null || paramName.isBlank() || expr == null) {
                continue;
            }
            String resolved = replacePlainTextPlaceholders(expr, values, true);
            if (resolved == null || resolved.isBlank()) {
                continue;
            }
            pairs.add(urlEncode(paramName.trim()) + "=" + urlEncode(resolved));
        }
        return pairs.isEmpty() ? "" : "?" + String.join("&", pairs);
    }

    private Map<String, String> renderHeaders(
        Map<String, String> headersTemplate,
        Map<String, Object> values
    ) {
        if (headersTemplate == null || headersTemplate.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headersTemplate.entrySet()) {
            String key = entry.getKey();
            String expr = entry.getValue();
            if (key == null || key.isBlank() || expr == null) {
                continue;
            }
            if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(key.trim())) {
                continue;
            }
            String resolved = replacePlainTextPlaceholders(expr, values, true);
            if (resolved != null && !resolved.isBlank()) {
                result.put(key.trim(), resolved.replace('\r', ' ').replace('\n', ' '));
            }
        }
        return result;
    }

    private String renderBody(String bodyTemplate, Map<String, Object> values) {
        // 先处理 JSON 引号内的 "{{slotKey}}"，确保字符串值被安全 JSON 转义；
        // 再处理裸占位符 {{slotKey}}，序列化为类型化 JSON 字面量（布尔、数字、数组、字符串等）。
        Matcher quoted = QUOTED_PLACEHOLDER_PATTERN.matcher(bodyTemplate);
        StringBuilder stage1 = new StringBuilder();
        while (quoted.find()) {
            String key = quoted.group(1);
            Object val = values.get(key);
            String replacement;
            if (val == null) {
                replacement = "null";
            } else {
                replacement = objectMapper.writeValueAsString(String.valueOf(val));
            }
            quoted.appendReplacement(stage1, Matcher.quoteReplacement(replacement));
        }
        quoted.appendTail(stage1);

        Matcher bare = PLACEHOLDER_PATTERN.matcher(stage1.toString());
        StringBuilder stage2 = new StringBuilder();
        while (bare.find()) {
            String key = bare.group(1);
            Object val = values.get(key);
            String replacement = val == null ? "null" : objectMapper.writeValueAsString(val);
            bare.appendReplacement(stage2, Matcher.quoteReplacement(replacement));
        }
        bare.appendTail(stage2);
        return stage2.toString();
    }

    private static String replacePlainTextPlaceholders(
        String template,
        Map<String, Object> values,
        boolean dropIfMissing
    ) {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(template);
        if (!matcher.find()) {
            return template;
        }
        matcher.reset();
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1);
            Object val = values.get(key);
            if (val == null) {
                if (dropIfMissing) {
                    return null;
                }
                matcher.appendReplacement(sb, "");
            } else {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(val)));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private CoercedValue coerceAndValidate(SlotSpec slot, Object raw) {
        Map<String, Object> rules = slot.validation() == null ? Collections.emptyMap() : slot.validation();
        String customErr = readString(rules.get("errorPrompt"));

        Object typed;
        try {
            typed = switch (slot.valueType()) {
                case STRING, PASSWORD, ENUM -> String.valueOf(raw).trim();
                case INTEGER -> {
                    if (raw instanceof Number num) {
                        yield num.longValue();
                    }
                    yield Long.parseLong(String.valueOf(raw).trim());
                }
                case NUMBER -> {
                    if (raw instanceof Number num) {
                        yield num.doubleValue();
                    }
                    yield Double.parseDouble(String.valueOf(raw).trim());
                }
                case BOOLEAN -> {
                    if (raw instanceof Boolean bool) {
                        yield bool;
                    }
                    String str = String.valueOf(raw).trim().toLowerCase();
                    if ("true".equals(str) || "1".equals(str) || "是".equals(str)) {
                        yield true;
                    }
                    if ("false".equals(str) || "0".equals(str) || "否".equals(str)) {
                        yield false;
                    }
                    throw new IllegalArgumentException("Invalid boolean");
                }
                case STRING_ARRAY -> {
                    if (raw instanceof Collection<?> col) {
                        List<String> list = new ArrayList<>();
                        for (Object item : col) {
                            if (item != null && !String.valueOf(item).isBlank()) {
                                list.add(String.valueOf(item).trim());
                            }
                        }
                        yield list;
                    }
                    String text = String.valueOf(raw).trim();
                    if (text.startsWith("[")) {
                        yield objectMapper.readValue(text, List.class);
                    }
                    List<String> split = new ArrayList<>();
                    for (String part : text.split("[,，]")) {
                        if (!part.isBlank()) {
                            split.add(part.trim());
                        }
                    }
                    yield split;
                }
            };
        } catch (RuntimeException ex) {
            return new CoercedValue(
                null,
                customErr != null ? customErr : slot.label() + " 格式不符合 " + slot.valueType() + " 要求"
            );
        }

        if (typed instanceof String strVal) {
            Integer minLen = readInt(rules.get("minLength"));
            if (minLen != null && strVal.length() < minLen) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 长度不能少于 " + minLen + " 个字符"
                );
            }
            Integer maxLen = readInt(rules.get("maxLength"));
            if (maxLen != null && strVal.length() > maxLen) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 长度不能超过 " + maxLen + " 个字符"
                );
            }
            Integer maxUtf8Bytes = readInt(rules.get("maxUtf8Bytes"));
            if (maxUtf8Bytes != null && strVal.getBytes(StandardCharsets.UTF_8).length > maxUtf8Bytes) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 不能超过 " + maxUtf8Bytes + " 字节"
                );
            }
            String regex = readString(rules.get("regex"));
            if (regex != null && !Pattern.matches(regex, strVal)) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 格式不合法"
                );
            }
            if (rules.get("enumOptions") instanceof Collection<?> options && !options.isEmpty()) {
                boolean matched = options.stream().anyMatch(opt -> strVal.equals(String.valueOf(opt)));
                if (!matched) {
                    return new CoercedValue(
                        null,
                        customErr != null ? customErr : slot.label() + " 必须为允许的枚举选项之一"
                    );
                }
            }
        } else if (typed instanceof Number numVal) {
            Double min = readDouble(rules.get("min"));
            if (min != null && numVal.doubleValue() < min) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 不能小于 " + min
                );
            }
            Double max = readDouble(rules.get("max"));
            if (max != null && numVal.doubleValue() > max) {
                return new CoercedValue(
                    null,
                    customErr != null ? customErr : slot.label() + " 不能大于 " + max
                );
            }
        }
        return new CoercedValue(typed, null);
    }

    private static boolean isEmptyValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof String str) {
            return str.isBlank();
        }
        return false;
    }

    private static String encodePathSegment(String segment) {
        return URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String readString(Object val) {
        if (val == null) {
            return null;
        }
        String str = String.valueOf(val).trim();
        return str.isEmpty() ? null : str;
    }

    private static Integer readInt(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number num) {
            return num.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Double readDouble(Object val) {
        if (val == null) {
            return null;
        }
        if (val instanceof Number num) {
            return num.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(val).trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private record CoercedValue(Object value, String error) {}

    /**
     * 供渲染器消费的轻量槽位定义。
     */
    public record SlotSpec(
        String slotKey,
        String label,
        SlotValueType valueType,
        boolean required,
        Map<String, Object> validation,
        Object defaultValue,
        boolean sensitive
    ) {}
}
