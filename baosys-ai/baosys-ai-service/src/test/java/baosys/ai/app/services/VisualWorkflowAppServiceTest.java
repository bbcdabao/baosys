package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CreateWorkflowRequest;
import baosys.ai.api.module.payloads.DryRunWorkflowRequest;
import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.PublishWorkflowRequest;
import baosys.ai.api.module.payloads.RollbackWorkflowRequest;
import baosys.ai.api.module.payloads.UpdateWorkflowDraftRequest;
import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import baosys.ai.api.module.responses.WorkflowDetailResponse;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowSummaryResponse;
import baosys.ai.api.module.responses.WorkflowVersionResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.model.ResolvedModel;
import baosys.ai.infra.persistence.VisualWorkflowEntity;
import baosys.ai.infra.persistence.VisualWorkflowRepository;
import baosys.ai.infra.persistence.VisualWorkflowVersionEntity;
import baosys.ai.infra.runtime.AiRuntimeClient;
import baosys.ai.infra.runtime.AiRuntimeProperties;
import baosys.ai.infra.runtime.RuntimeVisualWorkflowPayload;
import baosys.ai.infra.runtime.RuntimeWorkflowDryRunPayload;
import baosys.ai.infra.workflow.WorkflowDslValidator;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
    private VisualWorkflowAppService service;

    @BeforeEach
    void setUp() {
        repo = new InMemoryWorkflowRepo();
        lastDryRunPayload = new AtomicReference<>();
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
        service = new VisualWorkflowAppService(
            repo,
            new WorkflowDslValidator(),
            stubModelRouting,
            stubRuntimeClient,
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
