package baosys.ai.infra.persistence;

import java.time.OffsetDateTime;

/**
 * {@code ai_invocation_audit} 表实体。
 */
public record InvocationAuditEntity(
    long id,
    String traceId,
    long accountId,
    Long conversationId,
    Long templateId,
    String templateCode,
    String targetSystemCode,
    String httpMethod,
    String resolvedUrl,
    String maskedRequestJson,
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
