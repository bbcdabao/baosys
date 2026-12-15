package baosys.ai.api.module.responses;

/**
 * AI 模型连通性测试结果。
 */
public record ModelTestResponse(
    boolean success,
    int latencyMs,
    Integer httpStatus,
    String replyPreview,
    String errorMessage
) {}
