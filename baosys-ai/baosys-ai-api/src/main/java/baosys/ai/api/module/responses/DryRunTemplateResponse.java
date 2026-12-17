package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.HttpMethodType;
import java.util.List;
import java.util.Map;

/**
 * 模板在线调试结果（所有敏感槽位均自动脱敏，不返回原始密码或 Bearer 令牌）。
 */
public record DryRunTemplateResponse(
    String templateCode,
    HttpMethodType resolvedMethod,
    String resolvedUrl,
    Map<String, String> maskedHeaders,
    String maskedBody,
    List<String> missingRequiredSlots,
    Map<String, String> validationErrors,
    boolean executed,
    Integer httpStatus,
    boolean success,
    Object extractedResponse,
    String rawResponsePreview,
    String errorMessage,
    int latencyMs,
    Long auditId,
    List<WorkflowStepExecutionView> stepResults
) {
    public DryRunTemplateResponse(
        String templateCode,
        HttpMethodType resolvedMethod,
        String resolvedUrl,
        Map<String, String> maskedHeaders,
        String maskedBody,
        List<String> missingRequiredSlots,
        Map<String, String> validationErrors,
        boolean executed,
        Integer httpStatus,
        boolean success,
        Object extractedResponse,
        String rawResponsePreview,
        String errorMessage,
        int latencyMs,
        Long auditId
    ) {
        this(
            templateCode,
            resolvedMethod,
            resolvedUrl,
            maskedHeaders,
            maskedBody,
            missingRequiredSlots,
            validationErrors,
            executed,
            httpStatus,
            success,
            extractedResponse,
            rawResponsePreview,
            errorMessage,
            latencyMs,
            auditId,
            List.of()
        );
    }
}
