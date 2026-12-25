package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.InputMode;
import baosys.ai.api.module.payloads.WorkflowStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * {@code ai_conversation} 与 {@code ai_message} 持久化仓库（严格按 {@code account_id} 隔离）。
 */
@Repository
public class ConversationRepository {

    private static final String CONV_COLUMNS = """
        id, session_uuid, account_id, source_system_code, title, workflow_status,
        active_template_id, workflow_state_json::text, expires_at, created_at, updated_at,
        engine_type, thread_id, active_workflow_id, active_workflow_version
        """;

    private static final String MSG_COLUMNS = """
        id, conversation_id, role, input_mode, content, metadata_json::text, created_at
        """;

    private static final RowMapper<ConversationEntity> CONV_MAPPER = ConversationRepository::mapConversation;
    private static final RowMapper<ChatMessageEntity> MSG_MAPPER = ConversationRepository::mapMessage;

    private final JdbcTemplate jdbcTemplate;

    public ConversationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ConversationEntity> findByAccount(long accountId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return jdbcTemplate.query(
            "SELECT " + CONV_COLUMNS + " FROM ai_conversation "
                + "WHERE account_id = ? ORDER BY updated_at DESC, id DESC LIMIT ?",
            CONV_MAPPER,
            accountId,
            safeLimit
        );
    }

    public Optional<ConversationEntity> findByUuidAndAccount(String sessionUuid, long accountId) {
        List<ConversationEntity> rows = jdbcTemplate.query(
            "SELECT " + CONV_COLUMNS + " FROM ai_conversation "
                + "WHERE session_uuid = ? AND account_id = ?",
            CONV_MAPPER,
            sessionUuid,
            accountId
        );
        return rows.stream().findFirst();
    }

    public ConversationEntity insertConversation(ConversationEntity entity) {
        String engineType = entity.engineType() == null || entity.engineType().isBlank()
            ? ConversationEntity.ENGINE_LANGGRAPH
            : entity.engineType();
        String threadId = entity.threadId() == null || entity.threadId().isBlank()
            ? entity.sessionUuid()
            : entity.threadId();
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_conversation ("
                + "session_uuid, account_id, source_system_code, title, workflow_status, "
                + "active_template_id, workflow_state_json, expires_at, "
                + "engine_type, thread_id, active_workflow_id, active_workflow_version"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?) RETURNING " + CONV_COLUMNS,
            CONV_MAPPER,
            entity.sessionUuid(),
            entity.accountId(),
            entity.sourceSystemCode(),
            entity.title(),
            entity.workflowStatus().name(),
            entity.activeTemplateId(),
            entity.workflowStateJson(),
            entity.expiresAt(),
            engineType,
            threadId,
            entity.activeWorkflowId(),
            entity.activeWorkflowVersion()
        );
    }

    public ConversationEntity updateWorkflowState(
        long id,
        String title,
        WorkflowStatus status,
        Long activeTemplateId,
        String workflowStateJson,
        OffsetDateTime expiresAt
    ) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_conversation SET "
                + "title = COALESCE(?, title), workflow_status = ?, active_template_id = ?, "
                + "workflow_state_json = ?::jsonb, expires_at = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + CONV_COLUMNS,
            CONV_MAPPER,
            title,
            status.name(),
            activeTemplateId,
            workflowStateJson,
            expiresAt,
            id
        );
    }

    /**
     * 更新会话的引擎类型、LangGraph 线程标识与当前锁定工作流版本。
     */
    public ConversationEntity updateEngineBinding(
        long id,
        String engineType,
        String threadId,
        Long activeWorkflowId,
        Integer activeWorkflowVersion
    ) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_conversation SET "
                + "engine_type = ?, thread_id = ?, active_workflow_id = ?, "
                + "active_workflow_version = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + CONV_COLUMNS,
            CONV_MAPPER,
            engineType,
            threadId,
            activeWorkflowId,
            activeWorkflowVersion,
            id
        );
    }

    public int deleteByUuidAndAccount(String sessionUuid, long accountId) {
        return jdbcTemplate.update(
            "DELETE FROM ai_conversation WHERE session_uuid = ? AND account_id = ?",
            sessionUuid,
            accountId
        );
    }

    public ChatMessageEntity insertMessage(
        long conversationId,
        String role,
        InputMode inputMode,
        String content,
        String metadataJson
    ) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_message (conversation_id, role, input_mode, content, metadata_json) "
                + "VALUES (?, ?, ?, ?, ?::jsonb) RETURNING " + MSG_COLUMNS,
            MSG_MAPPER,
            conversationId,
            role,
            inputMode.name(),
            content,
            metadataJson == null ? "{}" : metadataJson
        );
    }

    public List<ChatMessageEntity> findMessages(long conversationId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return jdbcTemplate.query(
            "SELECT " + MSG_COLUMNS + " FROM ("
                + "SELECT " + MSG_COLUMNS + " FROM ai_message "
                + "WHERE conversation_id = ? ORDER BY created_at DESC, id DESC LIMIT ?"
                + ") sub ORDER BY created_at ASC, id ASC",
            MSG_MAPPER,
            conversationId,
            safeLimit
        );
    }

    private static ConversationEntity mapConversation(ResultSet rs, int rowNum) throws SQLException {
        return new ConversationEntity(
            rs.getLong("id"),
            rs.getString("session_uuid"),
            rs.getLong("account_id"),
            rs.getString("source_system_code"),
            rs.getString("title"),
            WorkflowStatus.valueOf(rs.getString("workflow_status")),
            rs.getObject("active_template_id", Long.class),
            rs.getString("workflow_state_json"),
            rs.getObject("expires_at", OffsetDateTime.class),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class),
            rs.getString("engine_type"),
            rs.getString("thread_id"),
            rs.getObject("active_workflow_id", Long.class),
            rs.getObject("active_workflow_version", Integer.class)
        );
    }

    private static ChatMessageEntity mapMessage(ResultSet rs, int rowNum) throws SQLException {
        return new ChatMessageEntity(
            rs.getLong("id"),
            rs.getLong("conversation_id"),
            rs.getString("role"),
            InputMode.valueOf(rs.getString("input_mode")),
            rs.getString("content"),
            rs.getString("metadata_json"),
            rs.getObject("created_at", OffsetDateTime.class)
        );
    }
}
