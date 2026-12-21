package baosys.ai.infra.persistence;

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
 * {@code ai_target_service} 持久化仓库。
 */
@Repository
public class TargetServiceRepository {

    private static final String SELECT_COLUMNS = """
        id, service_code, name, system_code, base_url, default_auth_mode,
        timeout_ms, enabled, created_by, created_at, updated_at
        """;

    private static final RowMapper<TargetServiceEntity> ROW_MAPPER = TargetServiceRepository::mapRow;

    private final JdbcTemplate jdbcTemplate;

    public TargetServiceRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<TargetServiceEntity> findPage(
        String systemCode,
        String keyword,
        Boolean enabled,
        int offset,
        int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT ").append(SELECT_COLUMNS)
            .append(" FROM ai_target_service WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, systemCode, keyword, enabled);
        sql.append(" ORDER BY system_code ASC, id DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        return jdbcTemplate.query(sql.toString(), ROW_MAPPER, params.toArray());
    }

    public long count(String systemCode, String keyword, Boolean enabled) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM ai_target_service WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendFilters(sql, params, systemCode, keyword, enabled);
        Long total = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return total == null ? 0L : total;
    }

    public Optional<TargetServiceEntity> findById(long id) {
        List<TargetServiceEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_target_service WHERE id = ?",
            ROW_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public Optional<TargetServiceEntity> findByServiceCode(String serviceCode) {
        List<TargetServiceEntity> rows = jdbcTemplate.query(
            "SELECT " + SELECT_COLUMNS + " FROM ai_target_service WHERE service_code = ?",
            ROW_MAPPER,
            serviceCode
        );
        return rows.stream().findFirst();
    }

    public boolean existsByServiceCode(String serviceCode) {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_target_service WHERE service_code = ?",
            Integer.class,
            serviceCode
        );
        return count != null && count > 0;
    }

    public TargetServiceEntity insert(TargetServiceEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_target_service ("
                + "service_code, name, system_code, base_url, default_auth_mode, "
                + "timeout_ms, enabled, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?) "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.serviceCode(),
            entity.name(),
            entity.systemCode(),
            entity.baseUrl(),
            entity.defaultAuthMode().name(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.createdBy()
        );
    }

    public TargetServiceEntity update(TargetServiceEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_target_service SET "
                + "name = ?, system_code = ?, base_url = ?, default_auth_mode = ?, "
                + "timeout_ms = ?, enabled = ?, updated_at = NOW() "
                + "WHERE id = ? "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.name(),
            entity.systemCode(),
            entity.baseUrl(),
            entity.defaultAuthMode().name(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.id()
        );
    }

    public int deleteById(long id) {
        return jdbcTemplate.update("DELETE FROM ai_target_service WHERE id = ?", id);
    }

    private static void appendFilters(
        StringBuilder sql,
        List<Object> params,
        String systemCode,
        String keyword,
        Boolean enabled
    ) {
        if (systemCode != null && !systemCode.isBlank()) {
            sql.append(" AND system_code = ?");
            params.add(systemCode.trim());
        }
        if (enabled != null) {
            sql.append(" AND enabled = ?");
            params.add(enabled);
        }
        if (keyword != null && !keyword.isBlank()) {
            String pattern = "%" + keyword.trim().toLowerCase() + "%";
            sql.append(
                " AND (LOWER(service_code) LIKE ? OR LOWER(name) LIKE ? OR LOWER(base_url) LIKE ?)"
            );
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
    }

    private static TargetServiceEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new TargetServiceEntity(
            rs.getLong("id"),
            rs.getString("service_code"),
            rs.getString("name"),
            rs.getString("system_code"),
            rs.getString("base_url"),
            TargetAuthMode.valueOf(rs.getString("default_auth_mode")),
            rs.getInt("timeout_ms"),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }
}
