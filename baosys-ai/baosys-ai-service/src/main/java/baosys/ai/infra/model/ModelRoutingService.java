package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * 三级模型路由服务：显式指定模型 -> 模板绑定模型 -> 平台全局默认/最高优先级启用模型。
 */
@Service
public class ModelRoutingService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ModelProviderRepository repository;
    private final AesGcmCryptoService cryptoService;
    private final ObjectMapper objectMapper;

    public ModelRoutingService(
        ModelProviderRepository repository,
        AesGcmCryptoService cryptoService,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
    }

    public ResolvedModel requireModel(ModelType type, Long preferredModelId, Long templateModelId) {
        return findModel(type, preferredModelId, templateModelId).orElseThrow(() -> new AiBusinessException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "AI_503_001",
            "尚未配置可用的 " + type + " 模型，请先在「AI 模型中心」添加并启用模型"
        ));
    }

    public Optional<ResolvedModel> findModel(ModelType type, Long preferredModelId, Long templateModelId) {
        ModelProviderEntity chosen = null;
        if (preferredModelId != null) {
            chosen = repository.findById(preferredModelId)
                .filter(m -> m.modelType() == type && m.enabled())
                .orElse(null);
        }
        if (chosen == null && templateModelId != null) {
            chosen = repository.findById(templateModelId)
                .filter(m -> m.modelType() == type && m.enabled())
                .orElse(null);
        }
        if (chosen == null) {
            List<ModelProviderEntity> candidates = repository.findActiveByTypeOrdered(type);
            if (!candidates.isEmpty()) {
                chosen = candidates.get(0);
            }
        }
        return Optional.ofNullable(chosen).map(this::toResolved);
    }

    private ResolvedModel toResolved(ModelProviderEntity entity) {
        return new ResolvedModel(
            entity.id(),
            entity.providerCode(),
            entity.modelType(),
            entity.protocol(),
            entity.baseUrl(),
            entity.modelName(),
            cryptoService.decrypt(entity.apiKeyCiphertext()),
            parseMap(entity.capabilitiesJson()),
            parseMap(entity.defaultParamsJson())
        );
    }

    private Map<String, Object> parseMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
    }
}
