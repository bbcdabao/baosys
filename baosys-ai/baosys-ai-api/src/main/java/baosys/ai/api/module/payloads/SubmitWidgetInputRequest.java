package baosys.ai.api.module.payloads;

import java.util.Map;

/**
 * 统一的小组件结构化提交请求（支持单槽位或微表单多槽位提交，敏感字段直入加密保险箱）。
 */
public record SubmitWidgetInputRequest(
    Map<String, Object> values,
    Map<String, String> sensitiveValues
) {}
