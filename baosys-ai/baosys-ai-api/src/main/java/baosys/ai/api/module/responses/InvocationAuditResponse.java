package baosys.ai.api.module.responses;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * AI 接口调用审计记录响应（敏感参数与认证凭据均已脱敏）。
 */
public record InvocationAuditResponse(
    long id,
    String traceId,
    long accountId,
    Long conversationId,
    Long templateId,
    String templateCode,
    String targetSystemCode,
    String httpMethod,
    String resolvedUrl,
    Map<String, Object> maskedRequest,
    Integer httpStatus,
    boolean success,
    String errorCode,
    String errorMessage,
    int latencyMs,
    String llmModelUsed,
    Integer promptTokens,
    Integer completionTokens,
    OffsetDateTime createdAt
) {}
