package baosys.ai.api.module.responses;

import java.util.Map;

/**
 * 前置联动查询返回的候选项，供用户点击或口述编号消歧选择。
 */
public record LookupCandidate(
    int index,
    String label,
    String value,
    Map<String, Object> resolvedSlots
) {}
