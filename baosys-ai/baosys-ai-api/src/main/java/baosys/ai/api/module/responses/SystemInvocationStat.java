package baosys.ai.api.module.responses;

import java.time.OffsetDateTime;

/**
 * 按子系统维度的 AI 出站调用统计摘要。
 */
public record SystemInvocationStat(
    String targetSystemCode,
    long totalCalls,
    long successCalls,
    long failedCalls,
    double successRate,
    int avgLatencyMs,
    int maxLatencyMs,
    long totalPromptTokens,
    long totalCompletionTokens,
    OffsetDateTime lastCalledAt
) {}
