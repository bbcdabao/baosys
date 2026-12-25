package baosys.ai.infra.workflow;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.responses.WorkflowValidationResponse;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 可视化工作流 JSON DSL 静态结构与安全校验器。
 *
 * <p>严格限定 8 种标准节点类型白名单，校验唯一入口、至少一个出口、边引用完整性、可达性，
 * 拦截危险脚本关键字，并按节点构成自动推导生效的 LangGraph 暴露模式（{@code TOOL} / {@code SUBGRAPH}）。</p>
 */
@Component
public class WorkflowDslValidator {

    public static final Set<String> ALLOWED_NODE_TYPES = Set.of(
        "start",
        "llm",
        "knowledge_retrieval",
        "condition",
        "human_input",
        "http_api",
        "sub_workflow",
        "end"
    );

    private static final int MAX_NODES = 60;
    private static final Pattern SAFE_NODE_ID = Pattern.compile("^[A-Za-z][A-Za-z0-9_-]{0,63}$");
    private static final Pattern DANGEROUS_EXPR = Pattern.compile(
        "(__import__|__builtins__|\\beval\\s*\\(|\\bexec\\s*\\(|\\bos\\.system\\b|\\bRuntime\\.getRuntime\\b)",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * 对给定 DSL 映射执行完整静态结构与安全校验。
     */
    @SuppressWarnings("unchecked")
    public WorkflowValidationResponse validate(
        Map<String, Object> dsl,
        WorkflowExposureMode configuredMode
    ) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (dsl == null || dsl.isEmpty()) {
            errors.add("工作流 DSL 不能为空");
            return new WorkflowValidationResponse(false, "SUBGRAPH", 0, 0, errors, warnings);
        }

        List<Map<String, Object>> nodes = extractMapList(dsl.get("nodes"));
        List<Map<String, Object>> edges = extractMapList(dsl.get("edges"));

        if (nodes.isEmpty()) {
            errors.add("工作流至少需要包含 start 和 end 节点");
            return new WorkflowValidationResponse(false, "SUBGRAPH", 0, edges.size(), errors, warnings);
        }
        if (nodes.size() > MAX_NODES) {
            errors.add("单张工作流节点数不能超过 " + MAX_NODES + " 个");
        }

        Map<String, String> nodeTypes = new HashMap<>();
        List<String> startIds = new ArrayList<>();
        List<String> endIds = new ArrayList<>();
        boolean hasHumanInput = false;

        for (Map<String, Object> node : nodes) {
            String id = readStr(node.get("id"));
            String type = readStr(node.get("type"));
            if (id == null || !SAFE_NODE_ID.matcher(id).matches()) {
                errors.add("存在非法节点 ID：" + id + "（须以字母开头，仅含字母数字下划线短横线）");
                continue;
            }
            if (nodeTypes.containsKey(id)) {
                errors.add("存在重复节点 ID：" + id);
                continue;
            }
            if (type == null || !ALLOWED_NODE_TYPES.contains(type)) {
                errors.add("节点 " + id + " 类型不支持：" + type);
                continue;
            }
            nodeTypes.put(id, type);
            if ("start".equals(type)) {
                startIds.add(id);
            } else if ("end".equals(type)) {
                endIds.add(id);
            } else if ("human_input".equals(type)) {
                hasHumanInput = true;
            }

            Map<String, Object> config = node.get("config") instanceof Map<?, ?> m
                ? (Map<String, Object>) m
                : Map.of();
            validateNodeConfig(id, type, config, errors, warnings);
        }

        if (startIds.size() != 1) {
            errors.add("工作流必须且只能包含 1 个 start 入口节点，当前数量：" + startIds.size());
        }
        if (endIds.isEmpty()) {
            errors.add("工作流至少需要包含 1 个 end 结束节点");
        }

        Map<String, List<String>> adjacency = new HashMap<>();
        for (Map<String, Object> edge : edges) {
            String source = readStr(edge.get("source"));
            String target = readStr(edge.get("target"));
            if (source == null || !nodeTypes.containsKey(source)) {
                errors.add("连线起点节点不存在：" + source);
                continue;
            }
            if (target == null || !nodeTypes.containsKey(target)) {
                errors.add("连线终点节点不存在：" + target);
                continue;
            }
            if (source.equals(target)) {
                errors.add("禁止节点自环连线：" + source);
                continue;
            }
            String cond = readStr(edge.get("condition"));
            if (cond != null && DANGEROUS_EXPR.matcher(cond).find()) {
                errors.add("连线 " + source + " -> " + target + " 条件表达式包含禁止的脚本关键字");
            }
            adjacency.computeIfAbsent(source, k -> new ArrayList<>()).add(target);
        }

        if (startIds.size() == 1) {
            Set<String> reachable = traverseReachable(startIds.get(0), adjacency);
            boolean anyEndReachable = endIds.stream().anyMatch(reachable::contains);
            if (!endIds.isEmpty() && !anyEndReachable) {
                errors.add("从 start 入口节点无法到达任何 end 结束节点，请检查连线");
            }
            for (String nodeId : nodeTypes.keySet()) {
                if (!reachable.contains(nodeId)) {
                    warnings.add("节点 " + nodeId + " 当前未从入口连通，执行时将被忽略");
                }
            }
            if (hasDirectedCycle(adjacency)) {
                warnings.add("检测到工作流存在有向循环路径，请确保分支配置了明确退出条件与合理的 recursionLimit");
            }
        }

        validateGuardrailSettings(dsl.get("settings"), errors);

        String effectiveMode = resolveEffectiveExposureMode(configuredMode, hasHumanInput);
        if (configuredMode == WorkflowExposureMode.TOOL && hasHumanInput) {
            warnings.add("工作流包含 human_input 交互中断节点，运行时将自动以 SUBGRAPH 形态挂起调度");
        }

        return new WorkflowValidationResponse(
            errors.isEmpty(),
            effectiveMode,
            nodes.size(),
            edges.size(),
            errors,
            warnings
        );
    }

    /**
     * 推导最终向 LangGraph 暴露的形态：含交互中断节点强制为 {@code SUBGRAPH}。
     */
    public String resolveEffectiveExposureMode(
        WorkflowExposureMode configuredMode,
        boolean hasHumanInput
    ) {
        if (hasHumanInput) {
            return "SUBGRAPH";
        }
        if (configuredMode == WorkflowExposureMode.SUBGRAPH) {
            return "SUBGRAPH";
        }
        if (configuredMode == WorkflowExposureMode.TOOL) {
            return "TOOL";
        }
        return "TOOL";
    }

    /**
     * 从原始 DSL 计算节点数（列表展示用）。
     */
    public int countNodes(Map<String, Object> dsl) {
        if (dsl == null) {
            return 0;
        }
        return extractMapList(dsl.get("nodes")).size();
    }

    /**
     * 检测 DSL 中是否包含 {@code human_input} 节点。
     */
    public boolean containsHumanInput(Map<String, Object> dsl) {
        if (dsl == null) {
            return false;
        }
        for (Map<String, Object> node : extractMapList(dsl.get("nodes"))) {
            if ("human_input".equals(readStr(node.get("type")))) {
                return true;
            }
        }
        return false;
    }

    private void validateNodeConfig(
        String id,
        String type,
        Map<String, Object> config,
        List<String> errors,
        List<String> warnings
    ) {
        if ("llm".equals(type)) {
            String prompt = readStr(config.get("prompt"));
            if (prompt == null) {
                errors.add("LLM 节点 " + id + " 必须配置 prompt 提示词");
            }
        } else if ("http_api".equals(type)) {
            boolean hasBoundTemplate = config.get("apiTemplateId") != null
                || config.get("templateId") != null;
            if (!hasBoundTemplate) {
                if (readStr(config.get("targetServiceCode")) == null) {
                    errors.add("HTTP 节点 " + id + " 必须绑定已登记接口或配置目标服务白名单编码 targetServiceCode");
                }
                if (readStr(config.get("path")) == null) {
                    errors.add("HTTP 节点 " + id + " 必须配置接口路径 path");
                }
            }
        } else if ("sub_workflow".equals(type)) {
            if (config.get("subWorkflowId") == null && readStr(config.get("subWorkflowCode")) == null) {
                errors.add("子工作流节点 " + id + " 必须指定目标 subWorkflowId 或 subWorkflowCode");
            }
        } else if ("human_input".equals(type)) {
            String widget = readStr(config.get("widgetType"));
            if (widget == null) {
                warnings.add("人工交互节点 " + id + " 未指定 widgetType，将默认使用 TEXT 输入");
            }
        }
    }

    private static void validateGuardrailSettings(Object rawSettings, List<String> errors) {
        if (!(rawSettings instanceof Map<?, ?> settings)) {
            return;
        }
        Object rawLimit = settings.get("recursionLimit");
        if (rawLimit instanceof Number num) {
            int limit = num.intValue();
            if (limit < 5 || limit > 100) {
                errors.add("护栏参数 settings.recursionLimit 必须在 5 到 100 之间");
            }
        }
        Object rawTimeout = settings.get("timeoutSeconds");
        if (rawTimeout instanceof Number num) {
            int timeout = num.intValue();
            if (timeout < 5 || timeout > 300) {
                errors.add("护栏参数 settings.timeoutSeconds 必须在 5 到 300 秒之间");
            }
        }
    }

    private static boolean hasDirectedCycle(Map<String, List<String>> adjacency) {
        Map<String, Integer> color = new HashMap<>();
        for (String node : adjacency.keySet()) {
            if (color.getOrDefault(node, 0) == 0 && dfsCycle(node, adjacency, color)) {
                return true;
            }
        }
        return false;
    }

    private static boolean dfsCycle(
        String node,
        Map<String, List<String>> adjacency,
        Map<String, Integer> color
    ) {
        color.put(node, 1);
        for (String next : adjacency.getOrDefault(node, List.of())) {
            int state = color.getOrDefault(next, 0);
            if (state == 1) {
                return true;
            }
            if (state == 0 && dfsCycle(next, adjacency, color)) {
                return true;
            }
        }
        color.put(node, 2);
        return false;
    }

    private static Set<String> traverseReachable(String startId, Map<String, List<String>> adjacency) {
        Set<String> visited = new HashSet<>();
        Queue<String> queue = new ArrayDeque<>();
        visited.add(startId);
        queue.add(startId);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String next : adjacency.getOrDefault(cur, List.of())) {
                if (visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return visited;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> extractMapList(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) {
                out.add((Map<String, Object>) m);
            }
        }
        return out;
    }

    private static String readStr(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }
}
