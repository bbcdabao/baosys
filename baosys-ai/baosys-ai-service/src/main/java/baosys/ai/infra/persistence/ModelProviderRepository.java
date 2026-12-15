package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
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
 * {@code ai_model_provider} 持久化仓库。
 */
@Repository
public class ModelProviderRepository {

    private static final String SELECT_COLUMNS = """
        id, provider_code, name, model_type, protocol, base_url, model_name,
        api_key_ciphertext, api_key_mask, capabilities_json::text, default_params_json::text,
        is_default, priority, enabled, created_by, created_at, updated_at
        """;

    private static final RowMapper<ModelProviderEntity> ROW_MAPPER = ModelProviderRepository::mapRow;

    private final JdbcTemplate jdbcTemplate;

    public ModelProviderRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<ModelProviderEntity> findPage(
        ModelType modelType,
        String keyword,
        Boolean enabled,
        int offset,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(SELECT_COLUMNS)
            .append(" FROM ai_model_provider WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, modelType, keyword, enabled);
        sql.append(" ORDER BY is_default DESC, priority ASC, id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    public long count(ModelType modelType, String keyword, Boolean enabled) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ai_model_provider WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, modelType, keyword, enabled);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total == null ? 0L : total;
    }

    public Optional<ModelProviderEntity> findById(long id) {
        List<ModelProviderEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_model_provider WHERE id = ?",
            ROW_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public List<ModelProviderEntity> findActiveByTypeOrdered(ModelType modelType) {
        return jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_model_provider "
                + "WHERE model_type = ? AND enabled = TRUE "
                + "ORDER BY is_default DESC, priority ASC, id ASC",
            ROW_MAPPER,
            modelType.name()
        );
    }

    public boolean existsByProviderCode(String providerCode) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_model_provider WHERE provider_code = ?",
            Integer.class,
            providerCode
        );
        return count != null && count > 0;
    }

    public void clearDefaultByModelType(ModelType modelType) {
        jdbcTemplate.update(
            "UPDATE ai_model_provider SET is_default = FALSE, updated_at = NOW() "
                + "WHERE model_type = ? AND is_default = TRUE",
            modelType.name()
        );
    }

    public ModelProviderEntity insert(ModelProviderEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_model_provider ("
                + "provider_code, name, model_type, protocol, base_url, model_name, "
                + "api_key_ciphertext, api_key_mask, capabilities_json, default_params_json, "
                + "is_default, priority, enabled, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?) "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.providerCode(),
            entity.name(),
            entity.modelType().name(),
            entity.protocol().name(),
            entity.baseUrl(),
            entity.modelName(),
            entity.apiKeyCiphertext(),
            entity.apiKeyMask(),
            entity.capabilitiesJson(),
            entity.defaultParamsJson(),
            entity.isDefault(),
            entity.priority(),
            entity.enabled(),
            entity.createdBy()
        );
    }

    public ModelProviderEntity update(ModelProviderEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_model_provider SET "
                + "name = ?, protocol = ?, base_url = ?, model_name = ?, "
                + "api_key_ciphertext = ?, api_key_mask = ?, "
                + "capabilities_json = ?::jsonb, default_params_json = ?::jsonb, "
                + "is_default = ?, priority = ?, enabled = ?, updated_at = NOW() "
                + "WHERE id = ? "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.name(),
            entity.protocol().name(),
            entity.baseUrl(),
            entity.modelName(),
            entity.apiKeyCiphertext(),
            entity.apiKeyMask(),
            entity.capabilitiesJson(),
            entity.defaultParamsJson(),
            entity.isDefault(),
            entity.priority(),
            entity.enabled(),
            entity.id()
        );
    }

    public ModelProviderEntity markDefault(long id) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_model_provider SET is_default = TRUE, enabled = TRUE, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            id
        );
    }

    public int deleteById(long id) {
        return jdbcTemplate.update("DELETE FROM ai_model_provider WHERE id = ?", id);
    }

    private static void appendFilters(
        StringBuilder sql,
        List<Object> params,
        ModelType modelType,
        String keyword,
        Boolean enabled
    ) {
        if (modelType != null) {
            sql.append(" AND model_type = ?");
            params.add(modelType.name());
        }
        if (enabled != null) {
            sql.append(" AND enabled = ?");
            params.add(enabled);
        }
        if (keyword != null && !keyword.isBlank()) {
            String pattern = "%" + keyword.trim().toLowerCase() + "%";
            sql.append(
                " AND (LOWER(provider_code) LIKE ? OR LOWER(name) LIKE ? OR LOWER(model_name) LIKE ?)"
            );
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
    }

    private static ModelProviderEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ModelProviderEntity(
            rs.getLong("id"),
            rs.getString("provider_code"),
            rs.getString("name"),
            ModelType.valueOf(rs.getString("model_type")),
            ModelProtocol.valueOf(rs.getString("protocol")),
            rs.getString("base_url"),
            rs.getString("model_name"),
            rs.getString("api_key_ciphertext"),
            rs.getString("api_key_mask"),
            rs.getString("capabilities_json"),
            rs.getString("default_params_json"),
            rs.getBoolean("is_default"),
            rs.getInt("priority"),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }
}
