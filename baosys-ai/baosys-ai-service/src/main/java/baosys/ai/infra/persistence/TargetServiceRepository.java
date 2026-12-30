package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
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
 * {@code ai_target_service}（AI 出站配置）持久化仓库。
 */
@Repository
public class TargetServiceRepository {

    private static final String SELECT_COLUMNS = """
        id, service_code, name, system_code, route_mode, base_url,
        discovery_service_id, discovery_scheme, context_path,
        default_auth_mode, static_headers_ciphertext, static_headers_mask_json::text,
        response_protocol, success_codes, allowed_path_prefixes_json::text,
        health_check_path, description, timeout_ms, enabled,
        created_by, created_at, updated_at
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
                + "service_code, name, system_code, route_mode, base_url, "
                + "discovery_service_id, discovery_scheme, context_path, "
                + "default_auth_mode, static_headers_ciphertext, static_headers_mask_json, "
                + "response_protocol, success_codes, allowed_path_prefixes_json, "
                + "health_check_path, description, timeout_ms, enabled, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?::jsonb, ?, ?, ?, ?, ?) "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.serviceCode(),
            entity.name(),
            entity.systemCode(),
            entity.effectiveRouteMode().name(),
            entity.baseUrl(),
            entity.discoveryServiceId(),
            entity.discoveryScheme() == null ? "http" : entity.discoveryScheme(),
            entity.contextPath(),
            entity.defaultAuthMode().name(),
            entity.staticHeadersCiphertext(),
            entity.staticHeadersMaskJson() == null ? "{}" : entity.staticHeadersMaskJson(),
            entity.effectiveResponseProtocol().name(),
            entity.successCodes(),
            entity.allowedPathPrefixesJson() == null ? "[]" : entity.allowedPathPrefixesJson(),
            entity.healthCheckPath(),
            entity.description(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.createdBy()
        );
    }

    public TargetServiceEntity update(TargetServiceEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_target_service SET "
                + "name = ?, system_code = ?, route_mode = ?, base_url = ?, "
                + "discovery_service_id = ?, discovery_scheme = ?, context_path = ?, "
                + "default_auth_mode = ?, static_headers_ciphertext = ?, "
                + "static_headers_mask_json = ?::jsonb, response_protocol = ?, "
                + "success_codes = ?, allowed_path_prefixes_json = ?::jsonb, "
                + "health_check_path = ?, description = ?, timeout_ms = ?, enabled = ?, "
                + "updated_at = NOW() "
                + "WHERE id = ? "
                + "RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            entity.name(),
            entity.systemCode(),
            entity.effectiveRouteMode().name(),
            entity.baseUrl(),
            entity.discoveryServiceId(),
            entity.discoveryScheme() == null ? "http" : entity.discoveryScheme(),
            entity.contextPath(),
            entity.defaultAuthMode().name(),
            entity.staticHeadersCiphertext(),
            entity.staticHeadersMaskJson() == null ? "{}" : entity.staticHeadersMaskJson(),
            entity.effectiveResponseProtocol().name(),
            entity.successCodes(),
            entity.allowedPathPrefixesJson() == null ? "[]" : entity.allowedPathPrefixesJson(),
            entity.healthCheckPath(),
            entity.description(),
            entity.timeoutMs(),
            entity.enabled(),
            entity.id()
        );
    }

    public Optional<TargetServiceEntity> updateEnabled(long id, boolean enabled) {
        List<TargetServiceEntity> rows = jdbcTemplate.query(
            "UPDATE ai_target_service SET enabled = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + SELECT_COLUMNS,
            ROW_MAPPER,
            enabled,
            id
        );
        return rows.stream().findFirst();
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
                " AND (LOWER(service_code) LIKE ? OR LOWER(name) LIKE ? "
                    + "OR LOWER(COALESCE(base_url, '')) LIKE ? "
                    + "OR LOWER(COALESCE(discovery_service_id, '')) LIKE ? "
                    + "OR LOWER(COALESCE(description, '')) LIKE ?)"
            );
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
    }

    private static TargetServiceEntity mapRow(ResultSet rs, int rowNum) throws SQLException {
        String routeModeRaw = rs.getString("route_mode");
        String protocolRaw = rs.getString("response_protocol");
        return new TargetServiceEntity(
            rs.getLong("id"),
            rs.getString("service_code"),
            rs.getString("name"),
            rs.getString("system_code"),
            routeModeRaw == null ? TargetRouteMode.STATIC_URL : TargetRouteMode.valueOf(routeModeRaw),
            rs.getString("base_url"),
            rs.getString("discovery_service_id"),
            rs.getString("discovery_scheme"),
            rs.getString("context_path"),
            TargetAuthMode.valueOf(rs.getString("default_auth_mode")),
            rs.getString("static_headers_ciphertext"),
            rs.getString("static_headers_mask_json"),
            protocolRaw == null
                ? TargetResponseProtocol.BAOSYS_STANDARD
                : TargetResponseProtocol.valueOf(protocolRaw),
            rs.getString("success_codes"),
            rs.getString("allowed_path_prefixes_json"),
            rs.getString("health_check_path"),
            rs.getString("description"),
            rs.getInt("timeout_ms"),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }
}
