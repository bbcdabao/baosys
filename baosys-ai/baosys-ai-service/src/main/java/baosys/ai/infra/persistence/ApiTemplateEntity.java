package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.TargetAuthMode;
import java.time.OffsetDateTime;

/**
 * {@code ai_api_template} 表实体。
 */
public record ApiTemplateEntity(
    long id,
    String templateCode,
    String name,
    String targetSystemCode,
    long targetServiceId,
    String intentDescription,
    String sampleUtterancesJson,
    String requiredPermission,
    HttpMethodType httpMethod,
    String pathTemplate,
    String queryTemplateJson,
    String headersTemplateJson,
    String bodyTemplate,
    TargetAuthMode authMode,
    CollectionStrategy collectionStrategy,
    RiskLevel riskLevel,
    boolean confirmRequired,
    String confirmPromptTemplate,
    String errorRecoveryRulesJson,
    String responseExtractPath,
    ReplyMode replyMode,
    String answerPrompt,
    String directReplyTemplate,
    Long llmModelId,
    Long ttsModelId,
    int version,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt,
    String workflowStepsJson
) {
    public ApiTemplateEntity(
        long id,
        String templateCode,
        String name,
        String targetSystemCode,
        long targetServiceId,
        String intentDescription,
        String sampleUtterancesJson,
        String requiredPermission,
        HttpMethodType httpMethod,
        String pathTemplate,
        String queryTemplateJson,
        String headersTemplateJson,
        String bodyTemplate,
        TargetAuthMode authMode,
        CollectionStrategy collectionStrategy,
        RiskLevel riskLevel,
        boolean confirmRequired,
        String confirmPromptTemplate,
        String errorRecoveryRulesJson,
        String responseExtractPath,
        ReplyMode replyMode,
        String answerPrompt,
        String directReplyTemplate,
        Long llmModelId,
        Long ttsModelId,
        int version,
        boolean enabled,
        long createdBy,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {
        this(
            id,
            templateCode,
            name,
            targetSystemCode,
            targetServiceId,
            intentDescription,
            sampleUtterancesJson,
            requiredPermission,
            httpMethod,
            pathTemplate,
            queryTemplateJson,
            headersTemplateJson,
            bodyTemplate,
            authMode,
            collectionStrategy,
            riskLevel,
            confirmRequired,
            confirmPromptTemplate,
            errorRecoveryRulesJson,
            responseExtractPath,
            replyMode,
            answerPrompt,
            directReplyTemplate,
            llmModelId,
            ttsModelId,
            version,
            enabled,
            createdBy,
            createdAt,
            updatedAt,
            "[]"
        );
    }
}
