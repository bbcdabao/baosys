package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.RiskLevel;
import java.util.List;
import java.util.Map;

/**
 * 高危/写操作执行前的二次确认卡片数据（含字段中文标签与多步工作流预览）。
 */
public record PendingConfirmation(
    String templateCode,
    String templateName,
    RiskLevel riskLevel,
    String promptText,
    Map<String, Object> maskedParams,
    Map<String, String> slotLabels,
    List<String> stepSummaries
) {
    public PendingConfirmation(
        String templateCode,
        String templateName,
        RiskLevel riskLevel,
        String promptText,
        Map<String, Object> maskedParams
    ) {
        this(templateCode, templateName, riskLevel, promptText, maskedParams, Map.of(), List.of());
    }
}
