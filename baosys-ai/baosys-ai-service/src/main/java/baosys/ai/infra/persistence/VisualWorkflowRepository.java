package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.payloads.WorkflowVersionStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * 可视化工作流（{@code ai_workflow} 与 {@code ai_workflow_version}）持久化仓库。
 */
@Repository
public class VisualWorkflowRepository {

    private static final String WF_COLUMNS = """
        id, workflow_code, name, description, target_system_code, exposure_mode,
        sample_utterances_json::text, required_permission, draft_dsl_json::text,
        published_version, enabled, created_by, created_at, updated_at
        """;

    private static final String VER_COLUMNS = """
        id, workflow_id, version, status, dsl_json::text, change_summary,
        published_by, published_at
        """;

    private static final RowMapper<VisualWorkflowEntity> WF_MAPPER = VisualWorkflowRepository::mapWorkflow;
    private static final RowMapper<VisualWorkflowVersionEntity> VER_MAPPER = VisualWorkflowRepository::mapVersion;

    private final JdbcTemplate jdbcTemplate;

    public VisualWorkflowRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<VisualWorkflowEntity> findAll(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return jdbcTemplate.query(
                "SELECT " + WF_COLUMNS + " FROM ai_workflow ORDER BY updated_at DESC, id DESC",
                WF_MAPPER
            );
        }
        String like = "%" + keyword.trim().toLowerCase() + "%";
        return jdbcTemplate.query(
            "SELECT " + WF_COLUMNS + " FROM ai_workflow "
                + "WHERE LOWER(workflow_code) LIKE ? OR LOWER(name) LIKE ? OR LOWER(description) LIKE ? "
                + "ORDER BY updated_at DESC, id DESC",
            WF_MAPPER,
            like,
            like,
            like
        );
    }

    /**
     * 按当前用户权限前置过滤所有已启用且已发布的可视化工作流。
     */
    public List<VisualWorkflowEntity> findAuthorizedPublished(Set<String> permissions) {
        Set<String> perms = permissions == null ? Set.of() : permissions;
        List<VisualWorkflowEntity> published = jdbcTemplate.query(
            "SELECT " + WF_COLUMNS + " FROM ai_workflow "
                + "WHERE enabled = TRUE AND published_version IS NOT NULL ORDER BY id ASC",
            WF_MAPPER
        );
        return published.stream()
            .filter(wf -> wf.requiredPermission() == null
                || wf.requiredPermission().isBlank()
                || perms.contains(wf.requiredPermission().trim()))
            .toList();
    }

    public Optional<VisualWorkflowEntity> findById(long id) {
        List<VisualWorkflowEntity> rows = jdbcTemplate.query(
            "SELECT " + WF_COLUMNS + " FROM ai_workflow WHERE id = ?",
            WF_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public Optional<VisualWorkflowEntity> findByCode(String code) {
        List<VisualWorkflowEntity> rows = jdbcTemplate.query(
            "SELECT " + WF_COLUMNS + " FROM ai_workflow WHERE workflow_code = ?",
            WF_MAPPER,
            code
        );
        return rows.stream().findFirst();
    }

    public boolean existsByCode(String code) {
        Integer cnt = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_workflow WHERE workflow_code = ?",
            Integer.class,
            code
        );
        return cnt != null && cnt > 0;
    }

    public VisualWorkflowEntity insert(VisualWorkflowEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_workflow ("
                + "workflow_code, name, description, target_system_code, exposure_mode, "
                + "sample_utterances_json, required_permission, draft_dsl_json, "
                + "published_version, enabled, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?, ?) RETURNING " + WF_COLUMNS,
            WF_MAPPER,
            entity.workflowCode(),
            entity.name(),
            entity.description(),
            entity.targetSystemCode(),
            entity.exposureMode().name(),
            entity.sampleUtterancesJson(),
            entity.requiredPermission(),
            entity.draftDslJson(),
            entity.publishedVersion(),
            entity.enabled(),
            entity.createdBy()
        );
    }

    public VisualWorkflowEntity updateDraft(VisualWorkflowEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_workflow SET "
                + "name = ?, description = ?, target_system_code = ?, exposure_mode = ?, "
                + "sample_utterances_json = ?::jsonb, required_permission = ?, "
                + "draft_dsl_json = ?::jsonb, enabled = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + WF_COLUMNS,
            WF_MAPPER,
            entity.name(),
            entity.description(),
            entity.targetSystemCode(),
            entity.exposureMode().name(),
            entity.sampleUtterancesJson(),
            entity.requiredPermission(),
            entity.draftDslJson(),
            entity.enabled(),
            entity.id()
        );
    }

    public void updatePublishedVersion(long workflowId, int publishedVersion, String draftDslJson) {
        jdbcTemplate.update(
            "UPDATE ai_workflow SET published_version = ?, draft_dsl_json = COALESCE(?::jsonb, draft_dsl_json), "
                + "updated_at = NOW() WHERE id = ?",
            publishedVersion,
            draftDslJson,
            workflowId
        );
    }

    public int deleteById(long id) {
        return jdbcTemplate.update("DELETE FROM ai_workflow WHERE id = ?", id);
    }

    public int findMaxVersion(long workflowId) {
        Integer max = jdbcTemplate.queryForObject(
            "SELECT COALESCE(MAX(version), 0) FROM ai_workflow_version WHERE workflow_id = ?",
            Integer.class,
            workflowId
        );
        return max == null ? 0 : max;
    }

    public void archivePublishedVersions(long workflowId) {
        jdbcTemplate.update(
            "UPDATE ai_workflow_version SET status = 'ARCHIVED' "
                + "WHERE workflow_id = ? AND status = 'PUBLISHED'",
            workflowId
        );
    }

    public VisualWorkflowVersionEntity insertVersion(VisualWorkflowVersionEntity ver) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_workflow_version ("
                + "workflow_id, version, status, dsl_json, change_summary, published_by"
                + ") VALUES (?, ?, ?, ?::jsonb, ?, ?) RETURNING " + VER_COLUMNS,
            VER_MAPPER,
            ver.workflowId(),
            ver.version(),
            ver.status().name(),
            ver.dslJson(),
            ver.changeSummary(),
            ver.publishedBy()
        );
    }

    public List<VisualWorkflowVersionEntity> findVersionsByWorkflowId(long workflowId) {
        return jdbcTemplate.query(
            "SELECT " + VER_COLUMNS + " FROM ai_workflow_version "
                + "WHERE workflow_id = ? ORDER BY version DESC",
            VER_MAPPER,
            workflowId
        );
    }

    public Optional<VisualWorkflowVersionEntity> findVersion(long workflowId, int version) {
        List<VisualWorkflowVersionEntity> rows = jdbcTemplate.query(
            "SELECT " + VER_COLUMNS + " FROM ai_workflow_version "
                + "WHERE workflow_id = ? AND version = ?",
            VER_MAPPER,
            workflowId,
            version
        );
        return rows.stream().findFirst();
    }

    private static VisualWorkflowEntity mapWorkflow(ResultSet rs, int rowNum) throws SQLException {
        return new VisualWorkflowEntity(
            rs.getLong("id"),
            rs.getString("workflow_code"),
            rs.getString("name"),
            rs.getString("description"),
            rs.getString("target_system_code"),
            WorkflowExposureMode.valueOf(rs.getString("exposure_mode")),
            rs.getString("sample_utterances_json"),
            rs.getString("required_permission"),
            rs.getString("draft_dsl_json"),
            rs.getObject("published_version", Integer.class),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }

    private static VisualWorkflowVersionEntity mapVersion(ResultSet rs, int rowNum) throws SQLException {
        return new VisualWorkflowVersionEntity(
            rs.getLong("id"),
            rs.getLong("workflow_id"),
            rs.getInt("version"),
            WorkflowVersionStatus.valueOf(rs.getString("status")),
            rs.getString("dsl_json"),
            rs.getString("change_summary"),
            rs.getLong("published_by"),
            rs.getObject("published_at", OffsetDateTime.class)
        );
    }
}
