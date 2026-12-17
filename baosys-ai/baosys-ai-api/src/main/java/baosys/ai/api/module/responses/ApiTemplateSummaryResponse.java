package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.TargetAuthMode;
import java.time.OffsetDateTime;

/**
 * 接口模板列表摘要响应。
 */
public record ApiTemplateSummaryResponse(
    long id,
    String templateCode,
    String name,
    String targetSystemCode,
    long targetServiceId,
    String targetServiceName,
    String requiredPermission,
    HttpMethodType httpMethod,
    String pathTemplate,
    TargetAuthMode authMode,
    CollectionStrategy collectionStrategy,
    RiskLevel riskLevel,
    boolean confirmRequired,
    ReplyMode replyMode,
    int slotCount,
    int stepCount,
    int version,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
