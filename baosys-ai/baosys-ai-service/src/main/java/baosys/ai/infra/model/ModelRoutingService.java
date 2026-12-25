package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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
    private static final List<String> FAST_MODEL_HINTS = List.of(
        "turbo", "flash", "mini", "lite", "fast", "haiku", "nano"
    );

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

    /**
     * 为意图路由与轻量节点选择低延迟快速 LLM 模型：
     * <ol>
     *   <li>优先匹配在 {@code capabilitiesJson} 或 {@code defaultParamsJson} 中显式标记
     *       {@code fastModel=true} / {@code fast=true} / {@code role="FAST"} 的启用 LLM；</li>
     *   <li>其次匹配与主模型不同、且名称或编码包含高速轻量标识（turbo/flash/mini/lite/fast/haiku/nano）的启用 LLM；</li>
     *   <li>若未配置独立快速模型则返回 {@link Optional#empty()}，由执行面自动回退至主模型。</li>
     * </ol>
     */
    public Optional<ResolvedModel> findFastLlmModel(Long primaryModelId) {
        if (repository == null) {
            return Optional.empty();
        }
        List<ModelProviderEntity> activeLlms = repository.findActiveByTypeOrdered(ModelType.LLM);
        if (activeLlms == null || activeLlms.isEmpty()) {
            return Optional.empty();
        }
        for (ModelProviderEntity entity : activeLlms) {
            if (isExplicitFastModel(entity)) {
                return Optional.of(toResolved(entity));
            }
        }
        for (ModelProviderEntity entity : activeLlms) {
            if (primaryModelId != null && primaryModelId.equals(entity.id())) {
                continue;
            }
            if (matchesFastModelNaming(entity)) {
                return Optional.of(toResolved(entity));
            }
        }
        return Optional.empty();
    }

    private boolean isExplicitFastModel(ModelProviderEntity entity) {
        return hasFastFlag(parseMapSafe(entity.capabilitiesJson()))
            || hasFastFlag(parseMapSafe(entity.defaultParamsJson()));
    }

    private static boolean hasFastFlag(Map<String, Object> map) {
        if (map.isEmpty()) {
            return false;
        }
        if (Boolean.TRUE.equals(map.get("fastModel")) || Boolean.TRUE.equals(map.get("fast"))) {
            return true;
        }
        Object role = map.get("role");
        return role instanceof String s && "FAST".equalsIgnoreCase(s.trim());
    }

    private static boolean matchesFastModelNaming(ModelProviderEntity entity) {
        String combined = ((entity.modelName() == null ? "" : entity.modelName()) + " "
            + (entity.providerCode() == null ? "" : entity.providerCode())).toLowerCase(Locale.ROOT);
        for (String hint : FAST_MODEL_HINTS) {
            if (combined.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> parseMapSafe(String json) {
        try {
            return parseMap(json);
        } catch (RuntimeException ignored) {
            return Collections.emptyMap();
        }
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
