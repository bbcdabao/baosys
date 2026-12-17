package baosys.ai.api.module.payloads;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;

/**
 * 新建接口调用模板请求（含参数槽位与引导工作流配置）。
 */
public record CreateApiTemplateRequest(
    @NotBlank(message = "模板编码不能为空")
    @Size(max = 64, message = "模板编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Z][A-Z0-9_-]*$", message = "模板编码须以大写字母开头，仅允许大写字母、数字、下划线和连字符")
    String templateCode,

    @NotBlank(message = "模板名称不能为空")
    @Size(max = 128, message = "模板名称不能超过 128 个字符")
    String name,

    @NotBlank(message = "目标子系统编码不能为空")
    @Size(max = 64, message = "目标子系统编码不能超过 64 个字符")
    @Pattern(regexp = "^[A-Z][A-Z0-9_]*$", message = "目标子系统编码格式不合法")
    String targetSystemCode,

    @NotNull(message = "必须绑定目标服务白名单")
    Long targetServiceId,

    @NotBlank(message = "意图描述不能为空")
    @Size(max = 2000, message = "意图描述不能超过 2000 个字符")
    String intentDescription,

    List<@NotBlank @Size(max = 200) String> sampleUtterances,

    @Size(max = 128, message = "所需权限码不能超过 128 个字符")
    String requiredPermission,

    @NotNull(message = "HTTP 方法不能为空")
    HttpMethodType httpMethod,

    @NotBlank(message = "请求路径模板不能为空")
    @Size(max = 512, message = "请求路径模板不能超过 512 个字符")
    String pathTemplate,

    Map<String, String> queryTemplate,

    Map<String, String> headersTemplate,

    @Size(max = 16000, message = "请求体模板不能超过 16000 个字符")
    String bodyTemplate,

    TargetAuthMode authMode,

    CollectionStrategy collectionStrategy,

    RiskLevel riskLevel,

    Boolean confirmRequired,

    @Size(max = 1000, message = "确认提示模板不能超过 1000 个字符")
    String confirmPromptTemplate,

    List<@Valid ErrorRecoveryRule> errorRecoveryRules,

    @Size(max = 256, message = "响应裁剪路径不能超过 256 个字符")
    String responseExtractPath,

    ReplyMode replyMode,

    @Size(max = 2000, message = "回答润色提示词不能超过 2000 个字符")
    String answerPrompt,

    @Size(max = 2000, message = "直接回复模板不能超过 2000 个字符")
    String directReplyTemplate,

    Long llmModelId,

    Long ttsModelId,

    Boolean enabled,

    List<@Valid TemplateSlotPayload> slots,

    List<@Valid WorkflowStepPayload> workflowSteps
) {
    public CreateApiTemplateRequest(
        String templateCode,
        String name,
        String targetSystemCode,
        Long targetServiceId,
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
        Boolean confirmRequired,
        String confirmPromptTemplate,
        List<ErrorRecoveryRule> errorRecoveryRules,
        String responseExtractPath,
        ReplyMode replyMode,
        String answerPrompt,
        String directReplyTemplate,
        Long llmModelId,
        Long ttsModelId,
        Boolean enabled,
        List<TemplateSlotPayload> slots
    ) {
        this(
            templateCode,
            name,
            targetSystemCode,
            targetServiceId,
            intentDescription,
            sampleUtterances,
            requiredPermission,
            httpMethod,
            pathTemplate,
            queryTemplate,
            headersTemplate,
            bodyTemplate,
            authMode,
            collectionStrategy,
            riskLevel,
            confirmRequired,
            confirmPromptTemplate,
            errorRecoveryRules,
            responseExtractPath,
            replyMode,
            answerPrompt,
            directReplyTemplate,
            llmModelId,
            ttsModelId,
            enabled,
            slots,
            List.of()
        );
    }
}
