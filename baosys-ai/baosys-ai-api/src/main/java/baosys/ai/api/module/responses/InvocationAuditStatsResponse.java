package baosys.ai.api.module.responses;

import java.util.List;

/**
 * AI 出站调用聚合统计响应。
 */
public record InvocationAuditStatsResponse(
    int days,
    long totalCalls,
    long successCalls,
    long failedCalls,
    double successRate,
    int avgLatencyMs,
    long totalPromptTokens,
    long totalCompletionTokens,
    List<SystemInvocationStat> systems
) {}
