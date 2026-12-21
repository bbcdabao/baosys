package baosys.ai.infra.runtime;

import java.util.List;
import java.util.Map;

/**
 * 经权限前置过滤后下发至 {@code baosys-ai-runtime} 的接口模板目录项（Tools / Subgraphs 双模式）。
 */
public record RuntimeTemplatePayload(
    long id,
    String templateCode,
    String name,
    String targetSystemCode,
    String intentDescription,
    List<String> sampleUtterances,
    String collectionStrategy,
    String riskLevel,
    boolean confirmRequired,
    String confirmPromptTemplate,
    String replyMode,
    String answerPrompt,
    String directReplyTemplate,
    String exposureMode,
    List<String> stepNames,
    List<RuntimeTemplateSlotPayload> slots,
    List<RuntimeErrorRecoveryPayload> errorRecoveryRules
) {

    /**
     * 模板单个槽位元数据。
     */
    public record RuntimeTemplateSlotPayload(
        String slotKey,
        String label,
        String valueType,
        boolean required,
        int askOrder,
        String extractHint,
        String promptQuestion,
        Map<String, Object> validation,
        Object defaultValue,
        boolean sensitive,
        boolean hasLookup,
        Map<String, Object> widgetConfig,
        boolean canGroupInMiniForm
    ) {}

    /**
     * 业务错误码单槽位回退规则。
     */
    public record RuntimeErrorRecoveryPayload(
        Integer httpStatus,
        String bizCode,
        String messageRegex,
        String targetSlotKey,
        String retryPrompt
    ) {}
}
