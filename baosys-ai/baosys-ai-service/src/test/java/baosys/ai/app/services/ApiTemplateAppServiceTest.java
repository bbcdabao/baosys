package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.CreateApiTemplateRequest;
import baosys.ai.api.module.payloads.DryRunTemplateRequest;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TemplateSlotPayload;
import baosys.ai.api.module.responses.ApiTemplateDetailResponse;
import baosys.ai.api.module.responses.DryRunTemplateResponse;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.SafeTemplateRenderer;
import baosys.ai.infra.template.TargetApiExecutor;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ApiTemplateAppServiceTest {

    private ApiTemplateAppService appService;

    @BeforeEach
    void setUp() {
        JsonMapper mapper = JsonMapper.builder().build();
        InMemoryTemplateRepository tplRepo = new InMemoryTemplateRepository();
        TargetServiceRepository svcRepo = new TargetServiceRepository(null) {
            @Override
            public Optional<TargetServiceEntity> findById(long id) {
                if (id == 1L) {
                    return Optional.of(new TargetServiceEntity(
                        1L, "MGR_GATEWAY", "Manager Gateway", "MGR", "http://127.0.0.1:8080",
                        TargetAuthMode.USER_JWT_PASSTHROUGH, 10_000, true, 101L,
                        OffsetDateTime.now(), OffsetDateTime.now()
                    ));
                }
                return Optional.empty();
            }
        };
        ModelProviderRepository modelRepo = new ModelProviderRepository(null);
        SafeTemplateRenderer renderer = new SafeTemplateRenderer(mapper);
        TargetApiExecutor executor = new TargetApiExecutor(null, mapper);
        appService = new ApiTemplateAppService(tplRepo, svcRepo, modelRepo, renderer, executor, mapper);
    }

    @Test
    void createsClonesTogglesAndDryRunPreviewsTemplateWithSensitiveMasking() {
        ApiTemplateDetailResponse created = appService.create(
            101L,
            new CreateApiTemplateRequest(
                "MGR_USER_CREATE",
                "创建后台账户",
                "MGR",
                1L,
                "创建新登录账户",
                List.of("创建账户"),
                "MGR:user:add",
                HttpMethodType.POST,
                "/api/baosys-manager/v1/users",
                Map.of(),
                Map.of(),
                "{\"name\":\"{{name}}\",\"pass\":\"{{pass}}\"}",
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                CollectionStrategy.ONE_BY_ONE,
                RiskLevel.WRITE,
                true,
                "确认创建 {{name}}？",
                List.of(),
                "$.data",
                ReplyMode.LLM_SUMMARY,
                "简短播报",
                null,
                null,
                null,
                true,
                List.of(
                    new TemplateSlotPayload("name", "账户名", SlotValueType.STRING, true, 10, null, "叫什么", Map.of(), null, false, null),
                    new TemplateSlotPayload("pass", "密码", SlotValueType.PASSWORD, true, 20, null, "密码", Map.of("minLength", 8), null, false, null)
                )
            )
        );

        // PASSWORD 槽位自动强制标记 sensitive=true。
        assertThat(created.slots()).hasSize(2);
        assertThat(created.slots().get(1).sensitive()).isTrue();

        // 重复编码返回 AI_409_101。
        assertThatThrownBy(() -> appService.create(
            101L,
            new CreateApiTemplateRequest(
                "MGR_USER_CREATE", "重复", "MGR", 1L, "desc", List.of(), null,
                HttpMethodType.GET, "/api/x", Map.of(), Map.of(), null,
                null, null, null, false, null, List.of(), null, null, null, null, null, null, true, List.of()
            )
        )).isInstanceOf(AiBusinessException.class).extracting("code").isEqualTo("AI_409_101");

        // 克隆自动生成 _COPY 编码且默认停用。
        ApiTemplateDetailResponse cloned = appService.cloneTemplate(101L, created.id());
        assertThat(cloned.templateCode()).isEqualTo("MGR_USER_CREATE_COPY");
        assertThat(cloned.enabled()).isFalse();
        assertThat(cloned.slots()).hasSize(2);

        // Dry-Run 仅预览：缺失密码时返回 missingRequiredSlots。
        DryRunTemplateResponse missingPreview = appService.dryRun(
            101L,
            "jwt-token",
            new DryRunTemplateRequest(created.id(), null, Map.of("name", "alice"), false)
        );
        assertThat(missingPreview.executed()).isFalse();
        assertThat(missingPreview.missingRequiredSlots()).containsExactly("pass");

        // Dry-Run 完整参数仅预览：密码在 maskedBody 中脱敏，Header 标明透传 JWT。
        DryRunTemplateResponse okPreview = appService.dryRun(
            101L,
            "jwt-token",
            new DryRunTemplateRequest(
                created.id(),
                null,
                Map.of("name", "alice", "pass", "Secret123456"),
                false
            )
        );
        assertThat(okPreview.success()).isTrue();
        assertThat(okPreview.maskedBody()).contains("\"pass\":\"******\"").doesNotContain("Secret123456");
        assertThat(okPreview.maskedHeaders().get("Authorization")).contains("******");
    }

    private static final class InMemoryTemplateRepository extends ApiTemplateRepository {

        private final AtomicLong tplSeq = new AtomicLong(1L);
        private final AtomicLong slotSeq = new AtomicLong(1L);
        private final Map<Long, ApiTemplateEntity> templates = new LinkedHashMap<>();
        private final Map<Long, List<ApiTemplateSlotEntity>> slots = new LinkedHashMap<>();

        InMemoryTemplateRepository() {
            super(null);
        }

        @Override
        public Optional<ApiTemplateEntity> findById(long id) {
            return Optional.ofNullable(templates.get(id));
        }

        @Override
        public boolean existsByTemplateCode(String templateCode) {
            return templates.values().stream().anyMatch(t -> t.templateCode().equals(templateCode));
        }

        @Override
        public ApiTemplateEntity insert(ApiTemplateEntity e) {
            long id = tplSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            ApiTemplateEntity saved = new ApiTemplateEntity(
                id, e.templateCode(), e.name(), e.targetSystemCode(), e.targetServiceId(),
                e.intentDescription(), e.sampleUtterancesJson(), e.requiredPermission(),
                e.httpMethod(), e.pathTemplate(), e.queryTemplateJson(), e.headersTemplateJson(),
                e.bodyTemplate(), e.authMode(), e.collectionStrategy(), e.riskLevel(),
                e.confirmRequired(), e.confirmPromptTemplate(), e.errorRecoveryRulesJson(),
                e.responseExtractPath(), e.replyMode(), e.answerPrompt(), e.directReplyTemplate(),
                e.llmModelId(), e.ttsModelId(), e.version(), e.enabled(), e.createdBy(), now, now
            );
            templates.put(id, saved);
            return saved;
        }

        @Override
        public void replaceSlots(long templateId, List<ApiTemplateSlotEntity> list) {
            List<ApiTemplateSlotEntity> copy = new ArrayList<>();
            for (ApiTemplateSlotEntity s : list) {
                copy.add(new ApiTemplateSlotEntity(
                    slotSeq.getAndIncrement(), templateId, s.slotKey(), s.label(), s.valueType(),
                    s.required(), s.askOrder(), s.extractHint(), s.promptQuestion(),
                    s.validationJson(), s.defaultValueJson(), s.sensitive(), s.lookupConfigJson()
                ));
            }
            slots.put(templateId, copy);
        }

        @Override
        public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
            return slots.getOrDefault(templateId, List.of());
        }

        @Override
        public int countSlotsByTemplateId(long templateId) {
            return findSlotsByTemplateId(templateId).size();
        }
    }
}
