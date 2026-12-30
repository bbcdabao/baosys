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
 * {@code ai_invocation_audit} 持久化仓库。
 */
@Repository
public class InvocationAuditRepository {

    private static final String SELECT_COLUMNS = """
        id, trace_id, account_id, conversation_id, template_id, template_code,
        target_system_code, http_method, resolved_url, masked_request_json::text,
        http_status, success, error_code, error_message, latency_ms,
        llm_model_used, prompt_tokens, completion_tokens, created_at
        """;

    private static final RowMapper<InvocationAuditEntity> ROW_MAPPER = InvocationAuditRepository::mapRow;

    private final JdbcTemplate jdbcTemplate;

    public InvocationAuditRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public InvocationAuditEntity insert(InvocationAuditEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_invocation_audit ("
                + "trace_id, account_id, conversation_id, template_id, template_code, "
                + "target_system_code, http_method, resolved_url, masked_request_json, "
                + "http_status, success, error_code, error_message, latency_ms, "
                + "llm_model_used, prompt_tokens, completion_tokens"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?) "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.traceId(),
            entity.accountId(),
            entity.conversationId(),
            entity.templateId(),
            entity.templateCode(),
            entity.targetSystemCode(),
            entity.httpMethod(),
            entity.resolvedUrl(),
            entity.maskedRequestJson(),
            entity.httpStatus(),
            entity.success(),
            entity.errorCode(),
            entity.errorMessage(),
            entity.latencyMs(),
            entity.llmModelUsed(),
            entity.promptTokens(),
            entity.completionTokens()
        );
    }

    public List<InvocationAuditEntity> findPage(
        String templateCode,
        String targetSystemCode,
        Boolean success,
        int offset,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(SELECT_COLUMNS)
            .append(" FROM ai_invocation_audit WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, templateCode, targetSystemCode, success);
        sql.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    public long count(String templateCode, String targetSystemCode, Boolean success) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ai_invocation_audit WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, templateCode, targetSystemCode, success);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total == null ? 0L : total;
    }

    public Optional<InvocationAuditEntity> findById(long id) {
        List<InvocationAuditEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_invocation_audit WHERE id = ?",
            ROW_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public List<SystemStatsRow> aggregateBySystemSince(OffsetDateTime since) {
        return jdbcTemplate.query(
            """
                SELECT target_system_code,
                       COUNT(*) AS total_calls,
                       COALESCE(SUM(CASE WHEN success THEN 1 ELSE 0 END), 0) AS success_calls,
                       COALESCE(ROUND(AVG(latency_ms))::integer, 0) AS avg_latency_ms,
                       COALESCE(MAX(latency_ms), 0) AS max_latency_ms,
                       COALESCE(SUM(COALESCE(prompt_tokens, 0)), 0) AS total_prompt_tokens,
                       COALESCE(SUM(COALESCE(completion_tokens, 0)), 0) AS total_completion_tokens,
                       MAX(created_at) AS last_called_at
                FROM ai_invocation_audit
                WHERE created_at >= ?
                GROUP BY target_system_code
                ORDER BY total_calls DESC, target_system_code ASC
                """,
            (rs, rowNum) -> new SystemStatsRow(
                rs.getString("target_system_code"),
                rs.getLong("total_calls"),
                rs.getLong("success_calls"),
                rs.getInt("avg_latency_ms"),
                rs.getInt("max_latency_ms"),
                rs.getLong("total_prompt_tokens"),
                rs.getLong("total_completion_tokens"),
                rs.getObject("last_called_at", OffsetDateTime.class)
            ),
            since
        );
    }

    /**
     * 按子系统维度聚合的原始统计行。
     */
    public record SystemStatsRow(
        String targetSystemCode,
        long totalCalls,
        long successCalls,
        int avgLatencyMs,
        int maxLatencyMs,
        long totalPromptTokens,
        long totalCompletionTokens,
        OffsetDateTime lastCalledAt
    ) {}

    private static void appendFilters(
        StringBuilder sql,
        List<Object> params,
        String templateCode,
        String targetSystemCode,
        Boolean success
    ) {
        if (templateCode != null && !templateCode.isBlank()) {
            sql.append(" AND template_code = ?");
            params.add(templateCode.trim());
        }
        if (targetSystemCode != null && !targetSystemCode.isBlank()) {
            sql.append(" AND target_system_code = ?");
            params.add(targetSystemCode.trim());
        }
        if (success != null) {
            sql.append(" AND success = ?");
            params.add(success);
        }
    }

    private static InvocationAuditEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new InvocationAuditEntity(
            rs.getLong("id"),
            rs.getString("trace_id"),
            rs.getLong("account_id"),
            rs.getObject("conversation_id", Long.class),
            rs.getObject("template_id", Long.class),
            rs.getString("template_code"),
            rs.getString("target_system_code"),
            rs.getString("http_method"),
            rs.getString("resolved_url"),
            rs.getString("masked_request_json"),
            rs.getObject("http_status", Integer.class),
            rs.getBoolean("success"),
            rs.getString("error_code"),
            rs.getString("error_message"),
            rs.getInt("latency_ms"),
            rs.getString("llm_model_used"),
            rs.getObject("prompt_tokens", Integer.class),
            rs.getObject("completion_tokens", Integer.class),
            rs.getObject("created_at", OffsetDateTime.class)
        );
    }
}
