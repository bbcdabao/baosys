package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.api.module.payloads.CreateModelProviderRequest;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.UpdateModelProviderRequest;
import baosys.ai.api.module.responses.ModelProviderResponse;
import baosys.ai.api.module.responses.ModelTestResponse;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.http.SafeUrlValidator;
import baosys.ai.infra.model.ModelProbeContext;
import baosys.ai.infra.model.ModelProbeRouter;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import baosys.common.api.PageResponse;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 模型配置应用服务，负责多模型 CRUD、默认模型切换与实时连通性测试。
 */
@Service
public class ModelProviderAppService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ModelProviderRepository repository;
    private final AesGcmCryptoService cryptoService;
    private final ModelProbeRouter probeRouter;
    private final ObjectMapper objectMapper;

    public ModelProviderAppService(
        ModelProviderRepository repository,
        AesGcmCryptoService cryptoService,
        ModelProbeRouter probeRouter,
        ObjectMapper objectMapper
    ) {
        this.repository = repository;
        this.cryptoService = cryptoService;
        this.probeRouter = probeRouter;
        this.objectMapper = objectMapper;
    }

    public PageResponse<ModelProviderResponse> list(
        ModelType modelType,
        String keyword,
        Boolean enabled,
        int page,
        int size
    ) {
        int offset = Math.multiplyExact(page, size);
        long total = repository.count(modelType, keyword, enabled);
        List<ModelProviderResponse> items = total == 0L
            ? List.of()
            : repository.findPage(modelType, keyword, enabled, offset, size)
                .stream()
                .map(this::toResponse)
                .toList();
        return PageResponse.of(items, total, page, size);
    }

    public ModelProviderResponse getById(long id) {
        return toResponse(requireById(id));
    }

    @Transactional
    public ModelProviderResponse create(long accountId, CreateModelProviderRequest request) {
        String providerCode = request.providerCode().trim();
        validateProtocolCompatibility(request.modelType(), request.protocol());
        String normalizedBaseUrl = SafeUrlValidator.normalizeModelBaseUrl(
            request.baseUrl(),
            request.protocol()
        );
        boolean enabled = request.enabled() == null || request.enabled();
        boolean isDefault = Boolean.TRUE.equals(request.isDefault());
        if (isDefault && !enabled) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_004",
                "停用状态的模型不能设为默认模型"
            );
        }
        if (repository.existsByProviderCode(providerCode)) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_001",
                "模型编码已存在: " + providerCode
            );
        }
        if (isDefault) {
            repository.clearDefaultByModelType(request.modelType());
        }

        String rawKey = normalizeBlankToNull(request.apiKey());
        String ciphertext = cryptoService.encrypt(rawKey);
        String mask = cryptoService.maskSecret(rawKey);
        int priority = request.priority() == null ? 100 : request.priority();

        ModelProviderEntity toInsert = new ModelProviderEntity(
            0L,
            providerCode,
            request.name().trim(),
            request.modelType(),
            request.protocol(),
            normalizedBaseUrl,
            request.modelName().trim(),
            ciphertext,
            mask,
            toJson(request.capabilities()),
            toJson(request.defaultParams()),
            isDefault,
            priority,
            enabled,
            accountId,
            null,
            null
        );
        try {
            return toResponse(repository.insert(toInsert));
        } catch (DataIntegrityViolationException ex) {
            throw new AiBusinessException(
                HttpStatus.CONFLICT,
                "AI_409_001",
                "模型编码已存在或默认模型冲突: " + providerCode
            );
        }
    }

    @Transactional
    public ModelProviderResponse update(long id, UpdateModelProviderRequest request) {
        ModelProviderEntity existing = requireById(id);
        validateProtocolCompatibility(existing.modelType(), request.protocol());
        String normalizedBaseUrl = SafeUrlValidator.normalizeModelBaseUrl(
            request.baseUrl(),
            request.protocol()
        );

        boolean enabled = request.enabled() == null ? existing.enabled() : request.enabled();
        boolean isDefault = request.isDefault() == null ? existing.isDefault() : request.isDefault();
        if (isDefault && !enabled) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_004",
                "停用状态的模型不能设为默认模型"
            );
        }
        if (isDefault && !existing.isDefault()) {
            repository.clearDefaultByModelType(existing.modelType());
        }

        String ciphertext = existing.apiKeyCiphertext();
        String mask = existing.apiKeyMask();
        if (Boolean.TRUE.equals(request.clearApiKey())) {
            ciphertext = null;
            mask = null;
        } else {
            String incomingKey = normalizeBlankToNull(request.apiKey());
            if (incomingKey != null) {
                ciphertext = cryptoService.encrypt(incomingKey);
                mask = cryptoService.maskSecret(incomingKey);
            }
        }

        String capabilitiesJson = request.capabilities() == null
            ? existing.capabilitiesJson()
            : toJson(request.capabilities());
        String defaultParamsJson = request.defaultParams() == null
            ? existing.defaultParamsJson()
            : toJson(request.defaultParams());
        int priority = request.priority() == null ? existing.priority() : request.priority();

        ModelProviderEntity updated = new ModelProviderEntity(
            existing.id(),
            existing.providerCode(),
            request.name().trim(),
            existing.modelType(),
            request.protocol(),
            normalizedBaseUrl,
            request.modelName().trim(),
            ciphertext,
            mask,
            capabilitiesJson,
            defaultParamsJson,
            isDefault,
            priority,
            enabled,
            existing.createdBy(),
            existing.createdAt(),
            existing.updatedAt()
        );
        return toResponse(repository.update(updated));
    }

    @Transactional
    public void delete(long id) {
        int deleted = repository.deleteById(id);
        if (deleted == 0) {
            throw new AiBusinessException(
                HttpStatus.NOT_FOUND,
                "AI_404_001",
                "模型配置不存在"
            );
        }
    }

    @Transactional
    public ModelProviderResponse setDefault(long id) {
        ModelProviderEntity existing = requireById(id);
        repository.clearDefaultByModelType(existing.modelType());
        return toResponse(repository.markDefault(id));
    }

    /**
     * 在事务外执行远端连通性测试，避免网络等待长时间占用数据库连接。
     */
    public ModelTestResponse testConnection(long id) {
        ModelProviderEntity entity = requireById(id);
        String plaintextKey = cryptoService.decrypt(entity.apiKeyCiphertext());
        ModelProbeContext context = new ModelProbeContext(
            entity.modelType(),
            entity.protocol(),
            entity.baseUrl(),
            entity.modelName(),
            plaintextKey,
            parseJsonMap(entity.capabilitiesJson()),
            parseJsonMap(entity.defaultParamsJson())
        );
        return probeRouter.probe(context);
    }

    private ModelProviderEntity requireById(long id) {
        return repository.findById(id).orElseThrow(() -> new AiBusinessException(
            HttpStatus.NOT_FOUND,
            "AI_404_001",
            "模型配置不存在"
        ));
    }

    private static void validateProtocolCompatibility(ModelType modelType, ModelProtocol protocol) {
        boolean compatible = switch (modelType) {
            case LLM, EMBEDDING, RERANK -> protocol == ModelProtocol.OPENAI_COMPATIBLE;
            case ASR -> protocol == ModelProtocol.DASHSCOPE_CHAT_AUDIO
                || protocol == ModelProtocol.OPENAI_WHISPER
                || protocol == ModelProtocol.BROWSER_WEB_SPEECH;
            case TTS -> protocol == ModelProtocol.DASHSCOPE_QWEN_TTS
                || protocol == ModelProtocol.OPENAI_AUDIO_SPEECH
                || protocol == ModelProtocol.BROWSER_WEB_SPEECH;
        };
        if (!compatible) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_003",
                "模型类型 " + modelType + " 不兼容协议 " + protocol
            );
        }
    }

    private ModelProviderResponse toResponse(ModelProviderEntity entity) {
        return new ModelProviderResponse(
            entity.id(),
            entity.providerCode(),
            entity.name(),
            entity.modelType(),
            entity.protocol(),
            entity.baseUrl(),
            entity.modelName(),
            entity.apiKeyCiphertext() != null && !entity.apiKeyCiphertext().isBlank(),
            entity.apiKeyMask(),
            parseJsonMap(entity.capabilitiesJson()),
            parseJsonMap(entity.defaultParamsJson()),
            entity.isDefault(),
            entity.priority(),
            entity.enabled(),
            entity.createdBy(),
            entity.createdAt(),
            entity.updatedAt()
        );
    }

    private String toJson(Map<String, Object> map) {
        Map<String, Object> safe = map == null ? Collections.emptyMap() : map;
        return objectMapper.writeValueAsString(safe);
    }

    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        Map<String, Object> parsed = objectMapper.readValue(json, MAP_TYPE);
        return parsed == null ? Collections.emptyMap() : new LinkedHashMap<>(parsed);
    }

    private static String normalizeBlankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
