package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.CreateWorkflowRequest;
import baosys.ai.api.module.payloads.DryRunWorkflowRequest;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.PublishWorkflowRequest;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.RollbackWorkflowRequest;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.UpdateWorkflowDraftRequest;
import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import baosys.ai.api.module.responses.WorkflowDetailResponse;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowSummaryResponse;
import baosys.ai.api.module.responses.WorkflowVersionResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateRepository;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.VisualWorkflowEntity;
import baosys.ai.infra.persistence.VisualWorkflowRepository;
import baosys.ai.infra.persistence.VisualWorkflowVersionEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeVisualWorkflowPayload;
import baosys.ai.infra.runtime.RuntimeWorkflowDryRunPayload;
import baosys.ai.infra.workflow.SensitiveSlotVault;
import baosys.ai.infra.workflow.WorkflowDslValidator;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class VisualWorkflowAppServiceTest {

    private InMemoryWorkflowRepo repo;
    private AtomicReference<RuntimeWorkflowDryRunPayload> lastDryRunPayload;
    private SensitiveSlotVault vault;
    private VisualWorkflowAppService service;

    @BeforeEach
    void setUp() {
        repo = new InMemoryWorkflowRepo();
        lastDryRunPayload = new AtomicReference<>();
        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        vault = new SensitiveSlotVault(new AesGcmCryptoService(cryptoProps));
        JsonMapper mapper = JsonMapper.builder().build();
        AiRuntimeClient stubRuntimeClient = new AiRuntimeClient(new AiRuntimeProperties(), mapper) {
            @Override
            public WorkflowDryRunResponse dryRunWorkflow(RuntimeWorkflowDryRunPayload payload) {
                lastDryRunPayload.set(payload);
                return new WorkflowDryRunResponse(
                    true,
                    "LANGGRAPH_RUNTIME",
                    false,
                    "工作流编译并试运行成功",
                    Map.of("ok", true),
                    List.of(new WorkflowDryRunResponse.WorkflowDryRunNodeTrace(
                        "n_start", "start", "开始", "DONE", 3, Map.of("userQuery", payload.userQuery()), null
                    )),
                    List.of(),
                    null,
                    15
                );
            }
        };
        ModelRoutingService stubModelRouting = new ModelRoutingService(null, null, mapper) {
            @Override
            public Optional<ResolvedModel> findModel(ModelType type, Long preferredId, Long templateId) {
                if (type != ModelType.LLM) {
                    return Optional.empty();
                }
                return Optional.of(new ResolvedModel(
                    1L,
                    "qwen",
                    ModelType.LLM,
                    ModelProtocol.OPENAI_COMPATIBLE,
                    "https://dashscope.aliyuncs.com/compatible-mode/v1",
                    "qwen-plus",
                    "sk-secret",
                    Map.of(),
                    Map.of()
                ));
            }
        };
        ApiTemplateRepository stubTemplateRepo = new ApiTemplateRepository(null) {
            @Override
            public Optional<ApiTemplateEntity> findById(long id) {
                if (id != 77L) {
                    return Optional.empty();
                }
                return Optional.of(new ApiTemplateEntity(
                    77L, "mgr_create_user", "创建系统账户", "MGR", 1L,
                    "创建新的登录账户", "[\"帮我建个账号\"]", "MGR:user:add",
                    HttpMethodType.POST, "/api/baosys-manager/v1/users",
                    "{}", "{}", "{\"name\":\"{{username}}\",\"password\":\"{{password}}\"}",
                    TargetAuthMode.USER_JWT_PASSTHROUGH,
                    CollectionStrategy.ONE_BY_ONE, RiskLevel.WRITE, true,
                    "确认创建账户 {{username}} 吗？", "[]", "data",
                    ReplyMode.LLM_SUMMARY, null, null, null, null, 1, true, 1L,
                    OffsetDateTime.now(), OffsetDateTime.now(), "[]"
                ));
            }

            @Override
            public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
                if (templateId != 77L) {
                    return List.of();
                }
                return List.of(
                    new ApiTemplateSlotEntity(
                        1L, 77L, "username", "账户登录名", SlotValueType.STRING,
                        true, 10, null, "请输入登录名", "{}", null, false, null
                    ),
                    new ApiTemplateSlotEntity(
                        2L, 77L, "password", "初始密码", SlotValueType.PASSWORD,
                        true, 20, null, "请输入初始密码", "{}", null, true, null
                    )
                );
            }
        };
        service = new VisualWorkflowAppService(
            repo,
            new WorkflowDslValidator(),
            stubModelRouting,
            stubRuntimeClient,
            null,
            vault,
            stubTemplateRepo,
            mapper
        );
    }

    @Test
    void publishRollbackAndLockedVersionCatalogResolution() {
        WorkflowDetailResponse created = service.createWorkflow(
            100L,
            new CreateWorkflowRequest(
                "wf_demo_flow",
                "演示工作流",
                "用于测试版本发布与锁定",
                "MGR",
                WorkflowExposureMode.AUTO,
                List.of("测试工作流"),
                "MGR:user:list",
                null,
                true
            )
        );
        assertThat(created.publishedVersion()).isNull();

        WorkflowVersionResponse v1 = service.publishWorkflow(
            100L,
            created.id(),
            new PublishWorkflowRequest("首次发布")
        );
        assertThat(v1.version()).isEqualTo(1);
        assertThat(v1.status()).isEqualTo(WorkflowVersionStatus.PUBLISHED);

        Map<String, Object> v2Dsl = Map.of(
            "schemaVersion", "1.0",
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "label", "开始v2", "config", Map.of()),
                Map.of(
                    "id", "n_pwd",
                    "type", "human_input",
                    "label", "密码框",
                    "config", Map.of("widgetType", "PASSWORD")
                ),
                Map.of("id", "n_end", "type", "end", "label", "结束v2", "config", Map.of())
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_pwd"),
                Map.of("id", "e2", "source", "n_pwd", "target", "n_end")
            )
        );
        service.updateWorkflowDraft(
            created.id(),
            new UpdateWorkflowDraftRequest(
                "演示工作流",
                "用于测试版本发布与锁定",
                "MGR",
                WorkflowExposureMode.AUTO,
                List.of("测试工作流"),
                "MGR:user:list",
                v2Dsl,
                true
            )
        );
        WorkflowVersionResponse v2 = service.publishWorkflow(
            100L,
            created.id(),
            new PublishWorkflowRequest("加入密码框")
        );
        assertThat(v2.version()).isEqualTo(2);

        // 无权限用户被前置裁剪
        assertThat(service.loadAuthorizedPublishedCatalog(Set.of("OTHER:perm"), null, null)).isEmpty();

        // 有权限的新会话默认命中最新 v2（含 human_input -> SUBGRAPH）
        List<RuntimeVisualWorkflowPayload> latestCatalog = service.loadAuthorizedPublishedCatalog(
            Set.of("MGR:user:list"),
            null,
            null
        );
        assertThat(latestCatalog).hasSize(1);
        assertThat(latestCatalog.get(0).version()).isEqualTo(2);
        assertThat(latestCatalog.get(0).exposureMode()).isEqualTo("SUBGRAPH");

        // 正在挂起中的旧会话精准锁定不可变 v1（无 human_input -> TOOL）
        List<RuntimeVisualWorkflowPayload> lockedCatalog = service.loadAuthorizedPublishedCatalog(
            Set.of("MGR:user:list"),
            created.id(),
            1
        );
        assertThat(lockedCatalog).hasSize(1);
        assertThat(lockedCatalog.get(0).version()).isEqualTo(1);
        assertThat(lockedCatalog.get(0).exposureMode()).isEqualTo("TOOL");

        // 回滚至 v1 会生成单调递增的 v3（不覆盖 v1 / v2 快照）
        WorkflowVersionResponse v3 = service.rollbackWorkflow(
            100L,
            created.id(),
            new RollbackWorkflowRequest(1, "紧急回退")
        );
        assertThat(v3.version()).isEqualTo(3);
        assertThat(service.listVersions(created.id())).hasSize(3);
    }

    @Test
    void importPresetWorkflowsIsIdempotentAndStaticDryRunWorks() {
        List<WorkflowSummaryResponse> first = service.importPresetWorkflows(1L);
        assertThat(first).hasSize(2);
        assertThat(first).extracting(WorkflowSummaryResponse::workflowCode)
            .containsExactlyInAnyOrder("wf_contractor_onboarding", "wf_session_inspection");

        // 重复导入幂等返回空列表
        assertThat(service.importPresetWorkflows(1L)).isEmpty();

        WorkflowSummaryResponse onboarding = first.stream()
            .filter(w -> "wf_contractor_onboarding".equals(w.workflowCode()))
            .findFirst()
            .orElseThrow();

        WorkflowDryRunResponse dryRun = service.dryRunWorkflow(
            1L,
            "",
            Set.of("MGR:user:add"),
            onboarding.id(),
            new DryRunWorkflowRequest("给外包新人建号", Map.of(), null, false, null)
        );
        assertThat(dryRun.success()).isTrue();
        assertThat(dryRun.engine()).isEqualTo("LANGGRAPH_RUNTIME");
        assertThat(dryRun.nodeTraces()).isNotEmpty();
        assertThat(lastDryRunPayload.get().workflowCode()).isEqualTo("wf_contractor_onboarding");
    }

    @Test
    void duplicateCodeThrowsConflict() {
        CreateWorkflowRequest req = new CreateWorkflowRequest(
            "wf_unique",
            "唯一工作流",
            "",
            "AI",
            WorkflowExposureMode.AUTO,
            List.of(),
            null,
            null,
            true
        );
        service.createWorkflow(1L, req);

        assertThatThrownBy(() -> service.createWorkflow(1L, req))
            .isInstanceOf(AiBusinessException.class)
            .hasMessageContaining("工作流编码已存在");
    }

    @Test
    void interactiveDryRunResumeConvertsSensitiveValuesToVaultTicketAndClearsOnFinish() {
        WorkflowDetailResponse created = service.createWorkflow(
            1L,
            new CreateWorkflowRequest(
                "wf_dryrun_vault",
                "沙箱密码票据测试",
                "",
                "MGR",
                WorkflowExposureMode.SUBGRAPH,
                List.of(),
                null,
                null,
                true
            )
        );

        WorkflowDryRunResponse resumed = service.dryRunWorkflow(
            1L,
            "jwt-1",
            Set.of("MGR:user:add"),
            created.id(),
            new DryRunWorkflowRequest(
                "",
                Map.of(),
                null,
                false,
                null,
                "dryrun-session-abc",
                "SECURE_SLOT",
                null,
                "initialPassword",
                Map.of(),
                Map.of("initialPassword", "TopSecret#2026")
            )
        );

        assertThat(resumed.success()).isTrue();
        RuntimeWorkflowDryRunPayload sent = lastDryRunPayload.get();
        assertThat(sent.dryRunId()).isEqualTo("dryrun-session-abc");
        assertThat(sent.resumeAction()).isEqualTo("SECURE_SLOT");
        assertThat(sent.resumeVaultTicket()).startsWith(SensitiveSlotVault.TICKET_PREFIX);
        assertThat(sent.resumeVaultTicket()).doesNotContain("TopSecret#2026");
        // Completed dry-run automatically clears temporary vault session
        assertThat(vault.hasValidTicket(1L, "dryrun-session-abc", sent.resumeVaultTicket())).isFalse();
    }

    @Test
    void createsStandardVisualWorkflowFromApiTemplateIdempotently() {
        WorkflowDetailResponse generated = service.createFromApiTemplate(100L, 77L, true);
        assertThat(generated.workflowCode()).isEqualTo("wf_tpl_mgr_create_user");
        assertThat(generated.effectiveExposureMode()).isEqualTo("SUBGRAPH");
        assertThat(generated.publishedVersion()).isEqualTo(1);
        assertThat(service.validateWorkflow(generated.id()).valid()).isTrue();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) generated.draftDsl().get("nodes");
        assertThat(nodes).extracting(n -> String.valueOf(n.get("id")))
            .contains("n_start", "n_extract", "n_form", "n_confirm", "n_branch", "n_api", "n_summary", "n_end");

        // Second call is idempotent and returns the same workflow
        WorkflowDetailResponse again = service.createFromApiTemplate(100L, 77L, false);
        assertThat(again.id()).isEqualTo(generated.id());
    }

    private static final class InMemoryWorkflowRepo extends VisualWorkflowRepository {

        private final AtomicLong wfSeq = new AtomicLong(1L);
        private final AtomicLong verSeq = new AtomicLong(1L);
        private final Map<Long, VisualWorkflowEntity> workflows = new LinkedHashMap<>();
        private final List<VisualWorkflowVersionEntity> versions = new ArrayList<>();

        InMemoryWorkflowRepo() {
            super(null);
        }

        @Override
        public List<VisualWorkflowEntity> findAll(String keyword) {
            return new ArrayList<>(workflows.values());
        }

        @Override
        public List<VisualWorkflowEntity> findAuthorizedPublished(Set<String> permissions) {
            Set<String> perms = permissions == null ? Set.of() : permissions;
            return workflows.values().stream()
                .filter(w -> w.enabled() && w.publishedVersion() != null)
                .filter(w -> w.requiredPermission() == null
                    || w.requiredPermission().isBlank()
                    || perms.contains(w.requiredPermission()))
                .toList();
        }

        @Override
        public Optional<VisualWorkflowEntity> findById(long id) {
            return Optional.ofNullable(workflows.get(id));
        }

        @Override
        public boolean existsByCode(String code) {
            return workflows.values().stream().anyMatch(w -> w.workflowCode().equals(code));
        }

        @Override
        public VisualWorkflowEntity insert(VisualWorkflowEntity e) {
            long id = wfSeq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            VisualWorkflowEntity saved = new VisualWorkflowEntity(
                id, e.workflowCode(), e.name(), e.description(), e.targetSystemCode(),
                e.exposureMode(), e.sampleUtterancesJson(), e.requiredPermission(),
                e.draftDslJson(), e.publishedVersion(), e.enabled(), e.createdBy(), now, now
            );
            workflows.put(id, saved);
            return saved;
        }

        @Override
        public VisualWorkflowEntity updateDraft(VisualWorkflowEntity e) {
            VisualWorkflowEntity prev = workflows.get(e.id());
            VisualWorkflowEntity updated = new VisualWorkflowEntity(
                prev.id(), prev.workflowCode(), e.name(), e.description(), e.targetSystemCode(),
                e.exposureMode(), e.sampleUtterancesJson(), e.requiredPermission(),
                e.draftDslJson(), prev.publishedVersion(), e.enabled(), prev.createdBy(),
                prev.createdAt(), OffsetDateTime.now()
            );
            workflows.put(updated.id(), updated);
            return updated;
        }

        @Override
        public void updatePublishedVersion(long workflowId, int publishedVersion, String draftDslJson) {
            VisualWorkflowEntity prev = workflows.get(workflowId);
            workflows.put(workflowId, new VisualWorkflowEntity(
                prev.id(), prev.workflowCode(), prev.name(), prev.description(), prev.targetSystemCode(),
                prev.exposureMode(), prev.sampleUtterancesJson(), prev.requiredPermission(),
                draftDslJson == null ? prev.draftDslJson() : draftDslJson,
                publishedVersion, prev.enabled(), prev.createdBy(), prev.createdAt(), OffsetDateTime.now()
            ));
        }

        @Override
        public int deleteById(long id) {
            versions.removeIf(v -> v.workflowId() == id);
            return workflows.remove(id) != null ? 1 : 0;
        }

        @Override
        public int findMaxVersion(long workflowId) {
            return versions.stream()
                .filter(v -> v.workflowId() == workflowId)
                .mapToInt(VisualWorkflowVersionEntity::version)
                .max()
                .orElse(0);
        }

        @Override
        public void archivePublishedVersions(long workflowId) {
            for (int i = 0; i < versions.size(); i++) {
                VisualWorkflowVersionEntity v = versions.get(i);
                if (v.workflowId() == workflowId && v.status() == WorkflowVersionStatus.PUBLISHED) {
                    versions.set(i, new VisualWorkflowVersionEntity(
                        v.id(), v.workflowId(), v.version(), WorkflowVersionStatus.ARCHIVED,
                        v.dslJson(), v.changeSummary(), v.publishedBy(), v.publishedAt()
                    ));
                }
            }
        }

        @Override
        public VisualWorkflowVersionEntity insertVersion(VisualWorkflowVersionEntity v) {
            VisualWorkflowVersionEntity saved = new VisualWorkflowVersionEntity(
                verSeq.getAndIncrement(), v.workflowId(), v.version(), v.status(),
                v.dslJson(), v.changeSummary(), v.publishedBy(), OffsetDateTime.now()
            );
            versions.add(saved);
            return saved;
        }

        @Override
        public List<VisualWorkflowVersionEntity> findVersionsByWorkflowId(long workflowId) {
            return versions.stream()
                .filter(v -> v.workflowId() == workflowId)
                .sorted(Comparator.comparingInt(VisualWorkflowVersionEntity::version).reversed())
                .toList();
        }

        @Override
        public Optional<VisualWorkflowVersionEntity> findVersion(long workflowId, int version) {
            return versions.stream()
                .filter(v -> v.workflowId() == workflowId && v.version() == version)
                .findFirst();
        }
    }
}
