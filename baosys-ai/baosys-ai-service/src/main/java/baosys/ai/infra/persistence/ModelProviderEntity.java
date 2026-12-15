package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import java.time.OffsetDateTime;

/**
 * {@code ai_model_provider} 表实体。
 */
public record ModelProviderEntity(
    long id,
    String providerCode,
    String name,
    ModelType modelType,
    ModelProtocol protocol,
    String baseUrl,
    String modelName,
    String apiKeyCiphertext,
    String apiKeyMask,
    String capabilitiesJson,
    String defaultParamsJson,
    boolean isDefault,
    int priority,
    boolean enabled,
    long createdBy,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
