package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.ErrorRecoveryRule;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * 接口模板完整详情响应（包含有序槽位列表、多步工作流步骤与错误恢复规则）。
 */
public record ApiTemplateDetailResponse(
    long id,
    String templateCode,
    String name,
    String targetSystemCode,
    long targetServiceId,
    String targetServiceCode,
    String targetServiceName,
    String targetServiceBaseUrl,
    String intentDescription,
    List<String> sampleUtterances,
    String requiredPermission,
    HttpMethodType httpMethod,
    String pathTemplate,
    Map<String, String> queryTemplate,
    Map<String, String> headersTemplate,
    String bodyTemplate,
    TargetAuthMode authMode,
    CollectionStrategy collectionStrategy,
    RiskLevel riskLevel,
    boolean confirmRequired,
    String confirmPromptTemplate,
    List<ErrorRecoveryRule> errorRecoveryRules,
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
    List<TemplateSlotResponse> slots,
    List<WorkflowStepPayload> workflowSteps
) {}
