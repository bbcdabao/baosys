package baosys.ai.api.module.responses;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import java.time.OffsetDateTime;
import java.util.Map;

/**
 * AI 模型配置响应，仅返回脱敏后的密钥掩码，不暴露任何明文或密文凭据。
 */
public record ModelProviderResponse(
    long id,
    String providerCode,
    String name,
    ModelType modelType,
    ModelProtocol protocol,
    String baseUrl,
    String modelName,
    boolean hasApiKey,
    String apiKeyMask,
    Map<String, Object> capabilities,
    Map<String, Object> defaultParams,
    boolean isDefault,
    int priority,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
