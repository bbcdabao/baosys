package baosys.ai.infra.template;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 轻量级无依赖 JSONPath 响应裁剪器，支持 {@code $}、{@code $.a.b}、{@code $.items[0]}
 * 以及 {@code $.items[*].field} 语法，用于在交给大模型润色前裁减无关字段。
 */
public final class JsonPathExtractor {

    private static final Pattern SEGMENT_PATTERN = Pattern.compile("^([^\\[]*)(?:\\[(\\*|\\d+)])?$");

    private JsonPathExtractor() {}

    /**
     * 按给定路径从 JSON 字符串提取目标数据并转为 Java 对象（Map/List/基本类型）。
     */
    public static Object extract(ObjectMapper mapper, String rawJson, String path) {
        if (rawJson == null || rawJson.isBlank()) {
            return null;
        }
        JsonNode root;
        try {
            root = mapper.readTree(rawJson);
        } catch (RuntimeException ex) {
            return rawJson;
        }
        JsonNode extracted = extractNode(mapper, root, path);
        if (extracted == null || extracted.isMissingNode() || extracted.isNull()) {
            return null;
        }
        return mapper.treeToValue(extracted, Object.class);
    }

    public static JsonNode extractNode(ObjectMapper mapper, JsonNode root, String path) {
        if (root == null || root.isMissingNode() || root.isNull()) {
            return null;
        }
        if (path == null || path.isBlank()) {
            return root;
        }
        String trimmed = path.trim();
        if ("$".equals(trimmed)) {
            return root;
        }
        if (trimmed.startsWith("$.")) {
            trimmed = trimmed.substring(2);
        } else if (trimmed.startsWith("$")) {
            trimmed = trimmed.substring(1);
        }
        String[] segments = trimmed.split("\\.");
        return traverse(mapper, root, segments, 0);
    }

    private static JsonNode traverse(
        ObjectMapper mapper,
        JsonNode current,
        String[] segments,
        int index
    ) {
        if (current == null || current.isMissingNode() || current.isNull()) {
            return null;
        }
        if (index >= segments.length) {
            return current;
        }
        String segment = segments[index].trim();
        if (segment.isEmpty()) {
            return traverse(mapper, current, segments, index + 1);
        }
        Matcher matcher = SEGMENT_PATTERN.matcher(segment);
        if (!matcher.matches()) {
            return null;
        }
        String fieldName = matcher.group(1);
        String bracket = matcher.group(2);

        JsonNode target = fieldName.isEmpty() ? current : current.path(fieldName);
        if (target.isMissingNode() || target.isNull()) {
            return null;
        }
        if (bracket == null) {
            return traverse(mapper, target, segments, index + 1);
        }
        if ("*".equals(bracket)) {
            if (!target.isArray()) {
                return null;
            }
            List<JsonNode> projected = new ArrayList<>();
            for (JsonNode element : target) {
                JsonNode sub = traverse(mapper, element, segments, index + 1);
                if (sub != null && !sub.isMissingNode()) {
                    projected.add(sub);
                }
            }
            return mapper.valueToTree(projected);
        }
        int arrIdx = Integer.parseInt(bracket);
        if (!target.isArray() || arrIdx < 0 || arrIdx >= target.size()) {
            return null;
        }
        return traverse(mapper, target.get(arrIdx), segments, index + 1);
    }
}
