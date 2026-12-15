package baosys.ai.infra.template;

import baosys.ai.api.module.payloads.HttpMethodType;
import java.util.List;
import java.util.Map;

/**
 * 模板渲染产物，同时保留用于执行的真实请求与用于审计/前端预览的脱敏请求。
 */
public record RenderedHttpRequest(
    HttpMethodType method,
    String resolvedUrl,
    String maskedUrl,
    Map<String, String> headers,
    Map<String, String> maskedHeaders,
    String body,
    String maskedBody,
    Map<String, Object> maskedSlotValues,
    List<String> missingRequiredSlots,
    Map<String, String> validationErrors
) {

    public boolean isReadyToExecute() {
        return missingRequiredSlots.isEmpty() && validationErrors.isEmpty();
    }
}
