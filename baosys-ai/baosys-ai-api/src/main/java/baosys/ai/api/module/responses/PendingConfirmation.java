package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.RiskLevel;
import java.util.Map;

/**
 * 高危/写操作执行前的二次确认卡片数据。
 */
public record PendingConfirmation(
    String templateCode,
    String templateName,
    RiskLevel riskLevel,
    String promptText,
    Map<String, Object> maskedParams
) {}
