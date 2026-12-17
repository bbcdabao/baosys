package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TargetAuthMode;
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
 * {@code ai_api_template} 与 {@code ai_api_template_slot} 持久化仓库。
 */
@Repository
public class ApiTemplateRepository {

    private static final String SELECT_COLUMNS = """
        id, template_code, name, target_system_code, target_service_id,
        intent_description, sample_utterances_json::text, required_permission,
        http_method, path_template, query_template_json::text, headers_template_json::text,
        body_template, auth_mode, collection_strategy, risk_level, confirm_required,
        confirm_prompt_template, error_recovery_rules_json::text, response_extract_path,
        reply_mode, answer_prompt, direct_reply_template, llm_model_id, tts_model_id,
        version, enabled, created_by, created_at, updated_at, workflow_steps_json::text
        """;

    private static final String SLOT_COLUMNS = """
        id, template_id, slot_key, label, value_type, required, ask_order,
        extract_hint, prompt_question, validation_json::text, default_value_json::text,
        sensitive, lookup_config_json::text, widget_config_json::text
        """;

    private static final RowMapper<ApiTemplateEntity> TEMPLATE_MAPPER = ApiTemplateRepository::mapTemplate;
    private static final RowMapper<ApiTemplateSlotEntity> SLOT_MAPPER = ApiTemplateRepository::mapSlot;

    private final JdbcTemplate jdbcTemplate;

    public ApiTemplateRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ApiTemplateEntity> findPage(
        String targetSystemCode,
        RiskLevel riskLevel,
        Boolean enabled,
        String keyword,
        int offset,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(SELECT_COLUMNS)
            .append(" FROM ai_api_template WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, targetSystemCode, riskLevel, enabled, keyword);
        sql.append(" ORDER BY target_system_code ASC, id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbcTemplate.query(sql.toString(), TEMPLATE_MAPPER, params.toArray());
    }

    public long count(
        String targetSystemCode,
        RiskLevel riskLevel,
        Boolean enabled,
        String keyword
    ) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ai_api_template WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, targetSystemCode, riskLevel, enabled, keyword);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total == null ? 0L : total;
    }

    public Optional<ApiTemplateEntity> findById(long id) {
        List<ApiTemplateEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_api_template WHERE id = ?",
            TEMPLATE_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public Optional<ApiTemplateEntity> findByTemplateCode(String templateCode) {
        List<ApiTemplateEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_api_template WHERE template_code = ?",
            TEMPLATE_MAPPER,
            templateCode
        );
        return rows.stream().findFirst();
    }

    public List<ApiTemplateEntity> findAllEnabled() {
        return jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_api_template "
                + "WHERE enabled = TRUE ORDER BY target_system_code ASC, id ASC",
            TEMPLATE_MAPPER
        );
    }

    public boolean existsByTemplateCode(String templateCode) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_api_template WHERE template_code = ?",
            Integer.class,
            templateCode
        );
        return count != null && count > 0;
    }

    public ApiTemplateEntity insert(ApiTemplateEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_api_template ("
                + "template_code, name, target_system_code, target_service_id, "
                + "intent_description, sample_utterances_json, required_permission, "
                + "http_method, path_template, query_template_json, headers_template_json, "
                + "body_template, auth_mode, collection_strategy, risk_level, confirm_required, "
                + "confirm_prompt_template, error_recovery_rules_json, response_extract_path, "
                + "reply_mode, answer_prompt, direct_reply_template, llm_model_id, tts_model_id, "
                + "version, enabled, created_by, workflow_steps_json"
                + ") VALUES ("
                + "?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?, ?, "
                + "?, ?::jsonb, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb"
                + ") RETURNING " + SELECT_COLUMNS,
            TEMPLATE_MAPPER,
            entity.templateCode(),
            entity.name(),
            entity.targetSystemCode(),
            entity.targetServiceId(),
            entity.intentDescription(),
            entity.sampleUtterancesJson(),
            entity.requiredPermission(),
            entity.httpMethod().name(),
            entity.pathTemplate(),
            entity.queryTemplateJson(),
            entity.headersTemplateJson(),
            entity.bodyTemplate(),
            entity.authMode().name(),
            entity.collectionStrategy().name(),
            entity.riskLevel().name(),
            entity.confirmRequired(),
            entity.confirmPromptTemplate(),
            entity.errorRecoveryRulesJson(),
            entity.responseExtractPath(),
            entity.replyMode().name(),
            entity.answerPrompt(),
            entity.directReplyTemplate(),
            entity.llmModelId(),
            entity.ttsModelId(),
            entity.version(),
            entity.enabled(),
            entity.createdBy(),
            entity.workflowStepsJson() == null ? "[]" : entity.workflowStepsJson()
        );
    }

    public ApiTemplateEntity update(ApiTemplateEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_api_template SET "
                + "name = ?, target_system_code = ?, target_service_id = ?, "
                + "intent_description = ?, sample_utterances_json = ?::jsonb, required_permission = ?, "
                + "http_method = ?, path_template = ?, query_template_json = ?::jsonb, "
                + "headers_template_json = ?::jsonb, body_template = ?, auth_mode = ?, "
                + "collection_strategy = ?, risk_level = ?, confirm_required = ?, "
                + "confirm_prompt_template = ?, error_recovery_rules_json = ?::jsonb, "
                + "response_extract_path = ?, reply_mode = ?, answer_prompt = ?, "
                + "direct_reply_template = ?, llm_model_id = ?, tts_model_id = ?, "
                + "workflow_steps_json = ?::jsonb, "
                + "version = version + 1, enabled = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + SELECT_COLUMNS,
            TEMPLATE_MAPPER,
            entity.name(),
            entity.targetSystemCode(),
            entity.targetServiceId(),
            entity.intentDescription(),
            entity.sampleUtterancesJson(),
            entity.requiredPermission(),
            entity.httpMethod().name(),
            entity.pathTemplate(),
            entity.queryTemplateJson(),
            entity.headersTemplateJson(),
            entity.bodyTemplate(),
            entity.authMode().name(),
            entity.collectionStrategy().name(),
            entity.riskLevel().name(),
            entity.confirmRequired(),
            entity.confirmPromptTemplate(),
            entity.errorRecoveryRulesJson(),
            entity.responseExtractPath(),
            entity.replyMode().name(),
            entity.answerPrompt(),
            entity.directReplyTemplate(),
            entity.llmModelId(),
            entity.ttsModelId(),
            entity.workflowStepsJson() == null ? "[]" : entity.workflowStepsJson(),
            entity.enabled(),
            entity.id()
        );
    }

    public ApiTemplateEntity updateEnabled(long id, boolean enabled) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_api_template SET enabled = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + SELECT_COLUMNS,
            TEMPLATE_MAPPER,
            enabled,
            id
        );
    }

    public int deleteById(long id) {
        return jdbcTemplate.update("DELETE FROM ai_api_template WHERE id = ?", id);
    }

    public List<ApiTemplateSlotEntity> findSlotsByTemplateId(long templateId) {
        return jdbcTemplate.query(
            "SELECT " + SLOT_COLUMNS + " FROM ai_api_template_slot "
                + "WHERE template_id = ? ORDER BY ask_order ASC, id ASC",
            SLOT_MAPPER,
            templateId
        );
    }

    public int countSlotsByTemplateId(long templateId) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_api_template_slot WHERE template_id = ?",
            Integer.class,
            templateId
        );
        return count == null ? 0 : count;
    }

    public void replaceSlots(long templateId, List<ApiTemplateSlotEntity> slots) {
        jdbcTemplate.update("DELETE FROM ai_api_template_slot WHERE template_id = ?", templateId);
        if (slots == null || slots.isEmpty()) {
            return;
        }
        for (ApiTemplateSlotEntity slot : slots) {
            jdbcTemplate.update(
                "INSERT INTO ai_api_template_slot ("
                    + "template_id, slot_key, label, value_type, required, ask_order, "
                    + "extract_hint, prompt_question, validation_json, default_value_json, "
                    + "sensitive, lookup_config_json, widget_config_json"
                    + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?::jsonb, ?::jsonb)",
                templateId,
                slot.slotKey(),
                slot.label(),
                slot.valueType().name(),
                slot.required(),
                slot.askOrder(),
                slot.extractHint(),
                slot.promptQuestion(),
                slot.validationJson(),
                slot.defaultValueJson(),
                slot.sensitive(),
                slot.lookupConfigJson(),
                slot.widgetConfigJson()
            );
        }
    }

    private static void appendFilters(
        StringBuilder sql,
        List<Object> params,
        String targetSystemCode,
        RiskLevel riskLevel,
        Boolean enabled,
        String keyword
    ) {
        if (targetSystemCode != null && !targetSystemCode.isBlank()) {
            sql.append(" AND target_system_code = ?");
            params.add(targetSystemCode.trim());
        }
        if (riskLevel != null) {
            sql.append(" AND risk_level = ?");
            params.add(riskLevel.name());
        }
        if (enabled != null) {
            sql.append(" AND enabled = ?");
            params.add(enabled);
        }
        if (keyword != null && !keyword.isBlank()) {
            String pattern = "%" + keyword.trim().toLowerCase() + "%";
            sql.append(
                " AND (LOWER(template_code) LIKE ? OR LOWER(name) LIKE ? OR LOWER(path_template) LIKE ?)"
            );
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
    }

    private static ApiTemplateEntity mapTemplate(ResultSet rs, int rowNum) throws SQLException {
        return new ApiTemplateEntity(
            rs.getLong("id"),
            rs.getString("template_code"),
            rs.getString("name"),
            rs.getString("target_system_code"),
            rs.getLong("target_service_id"),
            rs.getString("intent_description"),
            rs.getString("sample_utterances_json"),
            rs.getString("required_permission"),
            HttpMethodType.valueOf(rs.getString("http_method")),
            rs.getString("path_template"),
            rs.getString("query_template_json"),
            rs.getString("headers_template_json"),
            rs.getString("body_template"),
            TargetAuthMode.valueOf(rs.getString("auth_mode")),
            CollectionStrategy.valueOf(rs.getString("collection_strategy")),
            RiskLevel.valueOf(rs.getString("risk_level")),
            rs.getBoolean("confirm_required"),
            rs.getString("confirm_prompt_template"),
            rs.getString("error_recovery_rules_json"),
            rs.getString("response_extract_path"),
            ReplyMode.valueOf(rs.getString("reply_mode")),
            rs.getString("answer_prompt"),
            rs.getString("direct_reply_template"),
            rs.getObject("llm_model_id", Long.class),
            rs.getObject("tts_model_id", Long.class),
            rs.getInt("version"),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class),
            rs.getString("workflow_steps_json")
        );
    }

    private static ApiTemplateSlotEntity mapSlot(ResultSet rs, int rowNum) throws SQLException {
        return new ApiTemplateSlotEntity(
            rs.getLong("id"),
            rs.getLong("template_id"),
            rs.getString("slot_key"),
            rs.getString("label"),
            SlotValueType.valueOf(rs.getString("value_type")),
            rs.getBoolean("required"),
            rs.getInt("ask_order"),
            rs.getString("extract_hint"),
            rs.getString("prompt_question"),
            rs.getString("validation_json"),
            rs.getString("default_value_json"),
            rs.getBoolean("sensitive"),
            rs.getString("lookup_config_json"),
            rs.getString("widget_config_json")
        );
    }
}
