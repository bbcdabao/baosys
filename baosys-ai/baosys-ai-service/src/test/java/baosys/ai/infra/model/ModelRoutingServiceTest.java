package baosys.ai.infra.model;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ModelRoutingServiceTest {

    private AesGcmCryptoService crypto;
    private JsonMapper mapper;

    @BeforeEach
    void setUp() {
        AiCryptoProperties props = new AiCryptoProperties();
        props.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        crypto = new AesGcmCryptoService(props);
        mapper = JsonMapper.builder().build();
    }

    @Test
    void selectsExplicitFastModelBeforeLightweightNamingHint() {
        ModelProviderEntity primary = entity(1L, "qwen-max", "qwen-max", "{}", true, 10);
        ModelProviderEntity turbo = entity(2L, "qwen-turbo", "qwen-turbo", "{}", false, 20);
        ModelProviderEntity explicitFast = entity(
            3L, "custom-router", "deepseek-v3", "{\"role\":\"FAST\"}", false, 30
        );

        ModelRoutingService service = new ModelRoutingService(
            new StubModelRepo(List.of(primary, turbo, explicitFast)),
            crypto,
            mapper
        );

        Optional<ResolvedModel> resolved = service.findFastLlmModel(primary.id());
        assertThat(resolved).isPresent();
        assertThat(resolved.get().id()).isEqualTo(3L);
        assertThat(resolved.get().modelName()).isEqualTo("deepseek-v3");
    }

    @Test
    void fallsBackToLightweightNamedModelExcludingPrimary() {
        ModelProviderEntity primary = entity(1L, "gpt-4o", "gpt-4o", "{}", true, 10);
        ModelProviderEntity mini = entity(2L, "gpt-mini", "gpt-4o-mini", "{}", false, 20);

        ModelRoutingService service = new ModelRoutingService(
            new StubModelRepo(List.of(primary, mini)),
            crypto,
            mapper
        );

        Optional<ResolvedModel> resolved = service.findFastLlmModel(primary.id());
        assertThat(resolved).isPresent();
        assertThat(resolved.get().id()).isEqualTo(2L);

        // 只有单个非显式 fast 模型时返回 empty，由执行面自动复用主模型
        ModelRoutingService singleService = new ModelRoutingService(
            new StubModelRepo(List.of(mini)),
            crypto,
            mapper
        );
        assertThat(singleService.findFastLlmModel(mini.id())).isEmpty();
    }

    private ModelProviderEntity entity(
        long id,
        String code,
        String modelName,
        String capabilitiesJson,
        boolean isDefault,
        int priority
    ) {
        OffsetDateTime now = OffsetDateTime.now();
        return new ModelProviderEntity(
            id,
            code,
            code,
            ModelType.LLM,
            ModelProtocol.OPENAI_COMPATIBLE,
            "https://example.com/v1",
            modelName,
            crypto.encrypt("sk-test-" + id),
            "sk-***",
            capabilitiesJson,
            "{}",
            isDefault,
            priority,
            true,
            1L,
            now,
            now
        );
    }

    private static final class StubModelRepo extends ModelProviderRepository {

        private final List<ModelProviderEntity> active;

        StubModelRepo(List<ModelProviderEntity> active) {
            super(null);
            this.active = active;
        }

        @Override
        public List<ModelProviderEntity> findActiveByTypeOrdered(ModelType modelType) {
            return active;
        }
    }
}
