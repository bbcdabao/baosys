package baosys.ai.infra.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * 工作流运行审计主表（{@code ai_workflow_run}）与节点轨迹表（{@code ai_workflow_node_run}）仓库。
 */
@Repository
public class WorkflowRunRepository {

    private static final String RUN_COLUMNS = """
        id, run_uuid, workflow_id, workflow_code, workflow_version, account_id,
        conversation_id, trace_id, dry_run, status, masked_input_json::text,
        masked_output_json::text, error_message, latency_ms, started_at, finished_at
        """;

    private static final String NODE_COLUMNS = """
        id, run_id, node_id, node_type, node_label, status,
        masked_output_json::text, error_message, latency_ms, executed_at
        """;

    private static final RowMapper<WorkflowRunEntity> RUN_MAPPER = WorkflowRunRepository::mapRun;
    private static final RowMapper<WorkflowNodeRunEntity> NODE_MAPPER = WorkflowRunRepository::mapNodeRun;

    private final JdbcTemplate jdbcTemplate;

    public WorkflowRunRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public WorkflowRunEntity insertRun(WorkflowRunEntity run) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_workflow_run ("
                + "run_uuid, workflow_id, workflow_code, workflow_version, account_id, "
                + "conversation_id, trace_id, dry_run, status, masked_input_json, "
                + "masked_output_json, error_message, latency_ms, finished_at"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?) "
                + "RETURNING " + RUN_COLUMNS,
            RUN_MAPPER,
            run.runUuid(),
            run.workflowId(),
            run.workflowCode(),
            run.workflowVersion(),
            run.accountId(),
            run.conversationId(),
            run.traceId(),
            run.dryRun(),
            run.status(),
            run.maskedInputJson(),
            run.maskedOutputJson(),
            run.errorMessage(),
            run.latencyMs(),
            run.finishedAt()
        );
    }

    public void insertNodeRuns(long runId, List<WorkflowNodeRunEntity> nodes) {
        if (nodes == null || nodes.isEmpty()) {
            return;
        }
        for (WorkflowNodeRunEntity node : nodes) {
            jdbcTemplate.update(
                "INSERT INTO ai_workflow_node_run ("
                    + "run_id, node_id, node_type, node_label, status, "
                    + "masked_output_json, error_message, latency_ms"
                    + ") VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?)",
                runId,
                node.nodeId(),
                node.nodeType(),
                node.nodeLabel(),
                node.status(),
                node.maskedOutputJson(),
                node.errorMessage(),
                node.latencyMs()
            );
        }
    }

    public List<WorkflowRunEntity> findRuns(
        Long workflowId,
        String workflowCode,
        String status,
        Boolean dryRun,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(RUN_COLUMNS)
            .append(" FROM ai_workflow_run WHERE 1=1");
        List<Object> params = new ArrayList<>();

        if (workflowId != null) {
            sql.append(" AND workflow_id = ?");
            params.add(workflowId);
        }
        if (workflowCode != null && !workflowCode.isBlank()) {
            sql.append(" AND LOWER(workflow_code) LIKE ?");
            params.add("%" + workflowCode.trim().toLowerCase() + "%");
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND UPPER(status) = ?");
            params.add(status.trim().toUpperCase());
        }
        if (dryRun != null) {
            sql.append(" AND dry_run = ?");
            params.add(dryRun);
        }
        sql.append(" ORDER BY started_at DESC, id DESC LIMIT ?");
        params.add(Math.max(1, Math.min(limit, 200)));

        return jdbcTemplate.query(sql.toString(), RUN_MAPPER, params.toArray());
    }

    public Optional<WorkflowRunEntity> findRunById(long runId) {
        List<WorkflowRunEntity> rows = jdbcTemplate.query(
            "SELECT " + RUN_COLUMNS + " FROM ai_workflow_run WHERE id = ?",
            RUN_MAPPER,
            runId
        );
        return rows.stream().findFirst();
    }

    public List<WorkflowNodeRunEntity> findNodeRunsByRunId(long runId) {
        return jdbcTemplate.query(
            "SELECT " + NODE_COLUMNS + " FROM ai_workflow_node_run WHERE run_id = ? ORDER BY id ASC",
            NODE_MAPPER,
            runId
        );
    }

    private static WorkflowRunEntity mapRun(ResultSet rs, int rowNum) throws SQLException {
        return new WorkflowRunEntity(
            rs.getLong("id"),
            rs.getString("run_uuid"),
            rs.getObject("workflow_id", Long.class),
            rs.getString("workflow_code"),
            rs.getInt("workflow_version"),
            rs.getLong("account_id"),
            rs.getObject("conversation_id", Long.class),
            rs.getString("trace_id"),
            rs.getBoolean("dry_run"),
            rs.getString("status"),
            rs.getString("masked_input_json"),
            rs.getString("masked_output_json"),
            rs.getString("error_message"),
            rs.getInt("latency_ms"),
            rs.getObject("started_at", OffsetDateTime.class),
            rs.getObject("finished_at", OffsetDateTime.class)
        );
    }

    private static WorkflowNodeRunEntity mapNodeRun(ResultSet rs, int rowNum) throws SQLException {
        return new WorkflowNodeRunEntity(
            rs.getLong("id"),
            rs.getLong("run_id"),
            rs.getString("node_id"),
            rs.getString("node_type"),
            rs.getString("node_label"),
            rs.getString("status"),
            rs.getString("masked_output_json"),
            rs.getString("error_message"),
            rs.getInt("latency_ms"),
            rs.getObject("executed_at", OffsetDateTime.class)
        );
    }
}
