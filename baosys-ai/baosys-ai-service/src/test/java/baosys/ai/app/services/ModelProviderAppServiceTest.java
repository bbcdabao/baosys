package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CreateModelProviderRequest;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.UpdateModelProviderRequest;
import baosys.ai.api.module.responses.ModelProviderResponse;
import baosys.ai.api.module.responses.ModelTestResponse;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.model.ModelProbeAdapter;
import baosys.ai.infra.model.ModelProbeContext;
import baosys.ai.infra.model.ModelProbeRouter;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

class ModelProviderAppServiceTest {

    private InMemoryModelProviderRepository repository;
    private AesGcmCryptoService cryptoService;
    private ModelProviderAppService appService;
    private String lastProbedApiKey;

    @BeforeEach
    void setUp() {
        repository = new InMemoryModelProviderRepository();
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        cryptoService = new AesGcmCryptoService(props);
        ModelProbeAdapter stubAdapter = new ModelProbeAdapter() {
            @Override
            public boolean supports(ModelProtocol protocol) {
                return true;
            }

            @Override
            public ModelTestResponse probe(ModelProbeContext context) {
                lastProbedApiKey = context.apiKey();
                return new ModelTestResponse(true, 12, 200, "OK", null);
            }
        };
        appService = new ModelProviderAppService(
            repository,
            cryptoService,
            new ModelProbeRouter(List.of(stubAdapter)),
            JsonMapper.builder().build()
        );
    }

    @Test
    void handlesCreateUpdateMaskingDefaultSwitchAndProbe() {
        ModelProviderResponse created = appService.create(
            101L,
            new CreateModelProviderRequest(
                "qwen-plus",
                "通义千问 Plus",
                ModelType.LLM,
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1/",
                "qwen-plus",
                "sk-dashscope-secret-9988",
                Map.of("supportsToolCalling", true),
                Map.of(),
                true,
                10,
                true
            )
        );

        assertThat(created.baseUrl()).isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(created.hasApiKey()).isTrue();
        assertThat(created.apiKeyMask()).isEqualTo("sk-d****9988");
        assertThat(created.isDefault()).isTrue();
        assertThat(created.createdBy()).isEqualTo(101L);

        // 留空 apiKey 更新保留原密文，探针仍能解密出原密钥。
        ModelProviderResponse updated = appService.update(
            created.id(),
            new UpdateModelProviderRequest(
                "通义千问 Max",
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-max",
                "",
                false,
                null,
                null,
                null,
                5,
                true
            )
        );
        assertThat(updated.modelName()).isEqualTo("qwen-max");
        assertThat(updated.hasApiKey()).isTrue();
        assertThat(updated.apiKeyMask()).isEqualTo("sk-d****9988");

        ModelTestResponse testResult = appService.testConnection(created.id());
        assertThat(testResult.success()).isTrue();
        assertThat(lastProbedApiKey).isEqualTo("sk-dashscope-secret-9988");

        // 新增第二个模型并设为默认，原模型默认标记自动取消。
        ModelProviderResponse second = appService.create(
            101L,
            new CreateModelProviderRequest(
                "qwen-turbo",
                "通义千问 Turbo",
                ModelType.LLM,
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-turbo",
                null,
                null,
                null,
                false,
                20,
                true
            )
        );
        appService.setDefault(second.id());
        assertThat(appService.getById(second.id()).isDefault()).isTrue();
        assertThat(appService.getById(created.id()).isDefault()).isFalse();
    }

    @Test
    void rejectsIncompatibleProtocolDisabledDefaultAndDuplicateCode() {
        assertThatThrownBy(() -> appService.create(
            101L,
            new CreateModelProviderRequest(
                "bad-proto",
                "Bad",
                ModelType.LLM,
                ModelProtocol.DASHSCOPE_QWEN_TTS,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                null,
                null,
                null,
                false,
                100,
                true
            )
        ))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_400_003");

        assertThatThrownBy(() -> appService.create(
            101L,
            new CreateModelProviderRequest(
                "disabled-def",
                "Disabled Default",
                ModelType.LLM,
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                null,
                null,
                null,
                true,
                100,
                false
            )
        ))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_400_004");

        appService.create(
            101L,
            new CreateModelProviderRequest(
                "dup-code",
                "First",
                ModelType.LLM,
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                null,
                null,
                null,
                false,
                100,
                true
            )
        );

        assertThatThrownBy(() -> appService.create(
            101L,
            new CreateModelProviderRequest(
                "dup-code",
                "Second",
                ModelType.LLM,
                ModelProtocol.OPENAI_COMPATIBLE,
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                null,
                null,
                null,
                false,
                100,
                true
            )
        ))
            .isInstanceOf(AiBusinessException.class)
            .satisfies(ex -> {
                AiBusinessException biz = (AiBusinessException) ex;
                assertThat(biz.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                assertThat(biz.getCode()).isEqualTo("AI_409_001");
            });
    }

    private static final class InMemoryModelProviderRepository extends ModelProviderRepository {

        private final AtomicLong seq = new AtomicLong(1L);
        private final Map<Long, ModelProviderEntity> store = new LinkedHashMap<>();

        InMemoryModelProviderRepository() {
            super(null);
        }

        @Override
        public List<ModelProviderEntity> findPage(
            ModelType modelType,
            String keyword,
            Boolean enabled,
            int offset,
            int limit
        ) {
            return store.values().stream()
                .filter(e -> modelType == null || e.modelType() == modelType)
                .skip(offset)
                .limit(limit)
                .toList();
        }

        @Override
        public long count(ModelType modelType, String keyword, Boolean enabled) {
            return store.values().stream()
                .filter(e -> modelType == null || e.modelType() == modelType)
                .count();
        }

        @Override
        public Optional<ModelProviderEntity> findById(long id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public boolean existsByProviderCode(String providerCode) {
            return store.values().stream().anyMatch(e -> e.providerCode().equals(providerCode));
        }

        @Override
        public void clearDefaultByModelType(ModelType modelType) {
            for (Map.Entry<Long, ModelProviderEntity> entry : store.entrySet()) {
                ModelProviderEntity e = entry.getValue();
                if (e.modelType() == modelType && e.isDefault()) {
                    entry.setValue(new ModelProviderEntity(
                        e.id(), e.providerCode(), e.name(), e.modelType(), e.protocol(),
                        e.baseUrl(), e.modelName(), e.apiKeyCiphertext(), e.apiKeyMask(),
                        e.capabilitiesJson(), e.defaultParamsJson(), false, e.priority(),
                        e.enabled(), e.createdBy(), e.createdAt(), OffsetDateTime.now()
                    ));
                }
            }
        }

        @Override
        public ModelProviderEntity insert(ModelProviderEntity entity) {
            long id = seq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            ModelProviderEntity saved = new ModelProviderEntity(
                id, entity.providerCode(), entity.name(), entity.modelType(), entity.protocol(),
                entity.baseUrl(), entity.modelName(), entity.apiKeyCiphertext(), entity.apiKeyMask(),
                entity.capabilitiesJson(), entity.defaultParamsJson(), entity.isDefault(),
                entity.priority(), entity.enabled(), entity.createdBy(), now, now
            );
            store.put(id, saved);
            return saved;
        }

        @Override
        public ModelProviderEntity update(ModelProviderEntity entity) {
            ModelProviderEntity saved = new ModelProviderEntity(
                entity.id(), entity.providerCode(), entity.name(), entity.modelType(), entity.protocol(),
                entity.baseUrl(), entity.modelName(), entity.apiKeyCiphertext(), entity.apiKeyMask(),
                entity.capabilitiesJson(), entity.defaultParamsJson(), entity.isDefault(),
                entity.priority(), entity.enabled(), entity.createdBy(), entity.createdAt(),
                OffsetDateTime.now()
            );
            store.put(entity.id(), saved);
            return saved;
        }

        @Override
        public ModelProviderEntity markDefault(long id) {
            ModelProviderEntity e = store.get(id);
            ModelProviderEntity updated = new ModelProviderEntity(
                e.id(), e.providerCode(), e.name(), e.modelType(), e.protocol(),
                e.baseUrl(), e.modelName(), e.apiKeyCiphertext(), e.apiKeyMask(),
                e.capabilitiesJson(), e.defaultParamsJson(), true, e.priority(),
                true, e.createdBy(), e.createdAt(), OffsetDateTime.now()
            );
            store.put(id, updated);
            return updated;
        }

        @Override
        public int deleteById(long id) {
            return store.remove(id) == null ? 0 : 1;
        }
    }
}
