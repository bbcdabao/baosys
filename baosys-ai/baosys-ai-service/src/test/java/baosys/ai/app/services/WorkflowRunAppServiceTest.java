package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.api.module.responses.WorkflowRunDetailResponse;
import baosys.ai.api.module.responses.WorkflowRunSummaryResponse;
import baosys.ai.infra.persistence.WorkflowNodeRunEntity;
import baosys.ai.infra.persistence.WorkflowRunEntity;
import baosys.ai.infra.persistence.WorkflowRunRepository;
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

class WorkflowRunAppServiceTest {

    private InMemoryRunRepo repo;
    private WorkflowRunAppService service;

    @BeforeEach
    void setUp() {
        repo = new InMemoryRunRepo();
        service = new WorkflowRunAppService(repo, JsonMapper.builder().build());
    }

    @Test
    void recordsDryRunAndMasksAllSecretsRecursively() {
        WorkflowDryRunResponse dryRun = new WorkflowDryRunResponse(
            true,
            "LANGGRAPH_DSL",
            false,
            "建号成功",
            null,
            List.of(
                new WorkflowDryRunResponse.WorkflowDryRunNodeTrace(
                    "n_start", "start", "开始", "DONE", 2, Map.of("userQuery", "外包建号"), null
                ),
                new WorkflowDryRunResponse.WorkflowDryRunNodeTrace(
                    "n_api",
                    "http_api",
                    "建号接口",
                    "DONE",
                    35,
                    Map.of(
                        "password", "Plaintext#2026",
                        "vaultRef", "vault://tk_secret_123",
                        "authHeader", "Bearer jwt-top-secret",
                        "username", "ext_liming"
                    ),
                    null
                )
            ),
            List.of(),
            null,
            40
        );

        service.recordDryRunBestEffort(
            7L,
            "wf_contractor_onboarding",
            2,
            1001L,
            "给李明建号",
            Map.of("initialPassword", "RawPwd#123", "displayName", "李明"),
            dryRun
        );

        List<WorkflowRunSummaryResponse> runs = service.listRuns(7L, null, "COMPLETED", true, 20);
        assertThat(runs).hasSize(1);
        assertThat(runs.get(0).workflowCode()).isEqualTo("wf_contractor_onboarding");
        assertThat(runs.get(0).latencyMs()).isEqualTo(40);

        WorkflowRunDetailResponse detail = service.getRunDetail(runs.get(0).id());
        assertThat(detail.nodeRuns()).hasSize(2);
        assertThat(detail.maskedInput().toString()).doesNotContain("RawPwd#123");

        Map<String, Object> apiOut = detail.nodeRuns().get(1).maskedOutput();
        assertThat(apiOut).containsEntry("username", "ext_liming");
        assertThat(apiOut).containsEntry("password", "******");
        assertThat(apiOut).containsEntry("vaultRef", "******");
        assertThat(apiOut).containsEntry("authHeader", "******");
    }

    private static final class InMemoryRunRepo extends WorkflowRunRepository {

        private final AtomicLong runSeq = new AtomicLong(1L);
        private final AtomicLong nodeSeq = new AtomicLong(1L);
        private final Map<Long, WorkflowRunEntity> runs = new LinkedHashMap<>();
        private final List<WorkflowNodeRunEntity> nodes = new ArrayList<>();

        InMemoryRunRepo() {
            super(null);
        }

        @Override
        public WorkflowRunEntity insertRun(WorkflowRunEntity run) {
            long id = runSeq.getAndIncrement();
            WorkflowRunEntity saved = new WorkflowRunEntity(
                id, run.runUuid(), run.workflowId(), run.workflowCode(), run.workflowVersion(),
                run.accountId(), run.conversationId(), run.traceId(), run.dryRun(), run.status(),
                run.maskedInputJson(), run.maskedOutputJson(), run.errorMessage(),
                run.latencyMs(), OffsetDateTime.now(), run.finishedAt()
            );
            runs.put(id, saved);
            return saved;
        }

        @Override
        public void insertNodeRuns(long runId, List<WorkflowNodeRunEntity> items) {
            for (WorkflowNodeRunEntity n : items) {
                nodes.add(new WorkflowNodeRunEntity(
                    nodeSeq.getAndIncrement(), runId, n.nodeId(), n.nodeType(), n.nodeLabel(),
                    n.status(), n.maskedOutputJson(), n.errorMessage(), n.latencyMs(), OffsetDateTime.now()
                ));
            }
        }

        @Override
        public List<WorkflowRunEntity> findRuns(
            Long workflowId,
            String workflowCode,
            String status,
            Boolean dryRun,
            int limit
        ) {
            return runs.values().stream()
                .filter(r -> workflowId == null || workflowId.equals(r.workflowId()))
                .filter(r -> status == null || status.equalsIgnoreCase(r.status()))
                .filter(r -> dryRun == null || dryRun.equals(r.dryRun()))
                .limit(limit)
                .toList();
        }

        @Override
        public Optional<WorkflowRunEntity> findRunById(long runId) {
            return Optional.ofNullable(runs.get(runId));
        }

        @Override
        public List<WorkflowNodeRunEntity> findNodeRunsByRunId(long runId) {
            return nodes.stream().filter(n -> n.runId() == runId).toList();
        }
    }
}
