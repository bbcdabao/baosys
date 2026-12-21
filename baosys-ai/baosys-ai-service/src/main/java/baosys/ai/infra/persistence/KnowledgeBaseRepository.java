package baosys.ai.infra.persistence;

import baosys.ai.api.module.payloads.KnowledgeDocumentStatus;
import baosys.ai.api.module.payloads.KnowledgeVisibilityScope;
import baosys.ai.api.module.responses.KnowledgeCitation;
import baosys.ai.infra.kb.SimpleTextChunker;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * 企业知识库（{@code ai_knowledge_base} / {@code ai_kb_document} / {@code ai_kb_chunk}）持久化仓库。
 *
 * <p>检索查询严格在 SQL 层前置校验知识库与文档两级权限可见范围，严防无权文档泄漏。</p>
 */
@Repository
public class KnowledgeBaseRepository {

    private static final String KB_COLUMNS = """
        id, kb_code, name, description, embedding_model_id, rerank_model_id,
        embedding_dim, chunk_size, chunk_overlap, visibility_scope,
        required_permission, enabled, created_by, created_at, updated_at
        """;

    private static final String DOC_COLUMNS = """
        id, knowledge_base_id, title, file_name, mime_type, content_sha256,
        file_size_bytes, storage_path, raw_text, status, error_message, chunk_count,
        visibility_scope, required_permission, created_by, created_at, updated_at
        """;

    private static final String CHUNK_COLUMNS = """
        id, knowledge_base_id, document_id, chunk_index, section_title,
        content, token_estimate, metadata_json::text, embedding_dim, created_at
        """;

    private static final RowMapper<KnowledgeBaseEntity> KB_MAPPER = KnowledgeBaseRepository::mapKb;
    private static final RowMapper<KnowledgeDocumentEntity> DOC_MAPPER = KnowledgeBaseRepository::mapDoc;
    private static final RowMapper<KnowledgeChunkEntity> CHUNK_MAPPER = KnowledgeBaseRepository::mapChunk;

    private final JdbcTemplate jdbcTemplate;

    public KnowledgeBaseRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<KnowledgeBaseEntity> findAll(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return jdbcTemplate.query(
                "SELECT " + KB_COLUMNS + " FROM ai_knowledge_base ORDER BY id DESC",
                KB_MAPPER
            );
        }
        String like = "%" + keyword.trim().toLowerCase() + "%";
        return jdbcTemplate.query(
            "SELECT " + KB_COLUMNS + " FROM ai_knowledge_base "
                + "WHERE LOWER(kb_code) LIKE ? OR LOWER(name) LIKE ? OR LOWER(description) LIKE ? "
                + "ORDER BY id DESC",
            KB_MAPPER,
            like,
            like,
            like
        );
    }

    /**
     * 按当前登录用户的账户 ID 与权限集合前置过滤所有已启用且有权访问的知识库。
     */
    public List<KnowledgeBaseEntity> findAuthorizedEnabled(long accountId, Set<String> permissions) {
        List<KnowledgeBaseEntity> allEnabled = jdbcTemplate.query(
            "SELECT " + KB_COLUMNS + " FROM ai_knowledge_base WHERE enabled = TRUE ORDER BY id ASC",
            KB_MAPPER
        );
        return allEnabled.stream()
            .filter(kb -> isVisibleToUser(kb.visibilityScope(), kb.requiredPermission(), kb.createdBy(), accountId, permissions))
            .toList();
    }

    public Optional<KnowledgeBaseEntity> findById(long id) {
        List<KnowledgeBaseEntity> rows = jdbcTemplate.query(
            "SELECT " + KB_COLUMNS + " FROM ai_knowledge_base WHERE id = ?",
            KB_MAPPER,
            id
        );
        return rows.stream().findFirst();
    }

    public boolean existsByKbCode(String kbCode) {
        Integer cnt = jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM ai_knowledge_base WHERE kb_code = ?",
            Integer.class,
            kbCode
        );
        return cnt != null && cnt > 0;
    }

    public KnowledgeBaseEntity insert(KnowledgeBaseEntity entity) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_knowledge_base ("
                + "kb_code, name, description, embedding_model_id, rerank_model_id, "
                + "embedding_dim, chunk_size, chunk_overlap, visibility_scope, "
                + "required_permission, enabled, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING " + KB_COLUMNS,
            KB_MAPPER,
            entity.kbCode(),
            entity.name(),
            entity.description(),
            entity.embeddingModelId(),
            entity.rerankModelId(),
            entity.embeddingDim(),
            entity.chunkSize(),
            entity.chunkOverlap(),
            entity.visibilityScope().name(),
            entity.requiredPermission(),
            entity.enabled(),
            entity.createdBy()
        );
    }

    public KnowledgeBaseEntity update(KnowledgeBaseEntity entity) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_knowledge_base SET "
                + "name = ?, description = ?, embedding_model_id = ?, rerank_model_id = ?, "
                + "chunk_size = ?, chunk_overlap = ?, visibility_scope = ?, "
                + "required_permission = ?, enabled = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + KB_COLUMNS,
            KB_MAPPER,
            entity.name(),
            entity.description(),
            entity.embeddingModelId(),
            entity.rerankModelId(),
            entity.chunkSize(),
            entity.chunkOverlap(),
            entity.visibilityScope().name(),
            entity.requiredPermission(),
            entity.enabled(),
            entity.id()
        );
    }

    public int deleteById(long id) {
        return jdbcTemplate.update("DELETE FROM ai_knowledge_base WHERE id = ?", id);
    }

    public Map<Long, long[]> countDocumentsAndChunksByKbIds() {
        Map<Long, long[]> stats = new HashMap<>();
        jdbcTemplate.query(
            "SELECT knowledge_base_id, COUNT(*) AS doc_cnt, COALESCE(SUM(chunk_count), 0) AS chunk_cnt "
                + "FROM ai_kb_document GROUP BY knowledge_base_id",
            rs -> {
                stats.put(
                    rs.getLong("knowledge_base_id"),
                    new long[] { rs.getLong("doc_cnt"), rs.getLong("chunk_cnt") }
                );
            }
        );
        return stats;
    }

    public List<KnowledgeDocumentEntity> findDocumentsByKbId(long kbId) {
        return jdbcTemplate.query(
            "SELECT " + DOC_COLUMNS + " FROM ai_kb_document "
                + "WHERE knowledge_base_id = ? ORDER BY updated_at DESC, id DESC",
            DOC_MAPPER,
            kbId
        );
    }

    public Optional<KnowledgeDocumentEntity> findDocumentById(long kbId, long docId) {
        List<KnowledgeDocumentEntity> rows = jdbcTemplate.query(
            "SELECT " + DOC_COLUMNS + " FROM ai_kb_document "
                + "WHERE knowledge_base_id = ? AND id = ?",
            DOC_MAPPER,
            kbId,
            docId
        );
        return rows.stream().findFirst();
    }

    public KnowledgeDocumentEntity insertDocument(KnowledgeDocumentEntity doc) {
        return jdbcTemplate.queryForObject(
            "INSERT INTO ai_kb_document ("
                + "knowledge_base_id, title, file_name, mime_type, content_sha256, "
                + "file_size_bytes, storage_path, raw_text, status, error_message, "
                + "chunk_count, visibility_scope, required_permission, created_by"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING " + DOC_COLUMNS,
            DOC_MAPPER,
            doc.knowledgeBaseId(),
            doc.title(),
            doc.fileName(),
            doc.mimeType(),
            doc.contentSha256(),
            doc.fileSizeBytes(),
            doc.storagePath(),
            doc.rawText(),
            doc.status().name(),
            doc.errorMessage(),
            doc.chunkCount(),
            doc.visibilityScope() == null ? null : doc.visibilityScope().name(),
            doc.requiredPermission(),
            doc.createdBy()
        );
    }

    public KnowledgeDocumentEntity updateDocumentStatus(
        long docId,
        KnowledgeDocumentStatus status,
        String errorMessage,
        int chunkCount
    ) {
        return jdbcTemplate.queryForObject(
            "UPDATE ai_kb_document SET "
                + "status = ?, error_message = ?, chunk_count = ?, updated_at = NOW() "
                + "WHERE id = ? RETURNING " + DOC_COLUMNS,
            DOC_MAPPER,
            status.name(),
            errorMessage,
            chunkCount,
            docId
        );
    }

    public int deleteDocument(long kbId, long docId) {
        return jdbcTemplate.update(
            "DELETE FROM ai_kb_document WHERE knowledge_base_id = ? AND id = ?",
            kbId,
            docId
        );
    }

    public void replaceChunks(
        long kbId,
        long docId,
        List<SimpleTextChunker.ChunkDraft> chunks
    ) {
        jdbcTemplate.update("DELETE FROM ai_kb_chunk WHERE document_id = ?", docId);
        for (SimpleTextChunker.ChunkDraft draft : chunks) {
            jdbcTemplate.update(
                "INSERT INTO ai_kb_chunk ("
                    + "knowledge_base_id, document_id, chunk_index, section_title, "
                    + "content, token_estimate, metadata_json"
                    + ") VALUES (?, ?, ?, ?, ?, ?, '{}'::jsonb)",
                kbId,
                docId,
                draft.chunkIndex(),
                draft.sectionTitle(),
                draft.content(),
                draft.tokenEstimate()
            );
        }
    }

    public List<KnowledgeChunkEntity> findChunksByDocId(long docId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return jdbcTemplate.query(
            "SELECT " + CHUNK_COLUMNS + " FROM ai_kb_chunk "
                + "WHERE document_id = ? ORDER BY chunk_index ASC LIMIT ?",
            CHUNK_MAPPER,
            docId,
            safeLimit
        );
    }

    /**
     * Java 侧权限前置过滤的全文/关键词兜底检索（供未启用 Python Runtime 时直接体验知识库命中测试）。
     */
    public List<KnowledgeCitation> searchAuthorizedChunksFallback(
        long accountId,
        Set<String> permissions,
        List<Long> requestedKbIds,
        String query,
        int topK
    ) {
        List<KnowledgeBaseEntity> authorizedKbs = findAuthorizedEnabled(accountId, permissions);
        if (requestedKbIds != null && !requestedKbIds.isEmpty()) {
            Set<Long> wanted = Set.copyOf(requestedKbIds);
            authorizedKbs = authorizedKbs.stream().filter(kb -> wanted.contains(kb.id())).toList();
        }
        if (authorizedKbs.isEmpty() || query == null || query.isBlank()) {
            return List.of();
        }

        Map<Long, KnowledgeBaseEntity> kbMap = new HashMap<>();
        List<Long> allowedKbIds = new ArrayList<>();
        for (KnowledgeBaseEntity kb : authorizedKbs) {
            kbMap.put(kb.id(), kb);
            allowedKbIds.add(kb.id());
        }

        String placeholders = String.join(",", allowedKbIds.stream().map(id -> "?").toList());
        String cleanQuery = query.trim();
        String likePattern = "%" + cleanQuery.toLowerCase() + "%";

        List<Object> params = new ArrayList<>();
        params.add(cleanQuery);
        params.addAll(allowedKbIds);
        params.add(cleanQuery);
        params.add(likePattern);
        params.add(likePattern);
        params.add(Math.max(1, Math.min(topK * 4, 80)));

        String sql = "SELECT c.id AS chunk_id, c.knowledge_base_id, c.document_id, c.chunk_index, "
            + "c.section_title, c.content, d.title AS doc_title, "
            + "d.visibility_scope AS doc_scope, d.required_permission AS doc_perm, d.created_by AS doc_owner, "
            + "ts_rank(c.content_tsv, plainto_tsquery('simple', ?)) AS fts_score "
            + "FROM ai_kb_chunk c "
            + "JOIN ai_kb_document d ON d.id = c.document_id "
            + "WHERE c.knowledge_base_id IN (" + placeholders + ") "
            + "AND d.status = 'READY' "
            + "AND (c.content_tsv @@ plainto_tsquery('simple', ?) "
            + "  OR LOWER(c.content) LIKE ? OR LOWER(COALESCE(c.section_title, '')) LIKE ?) "
            + "ORDER BY fts_score DESC, c.id ASC LIMIT ?";

        List<RawCandidate> rawRows = jdbcTemplate.query(sql, (rs, rowNum) -> {
            String docScopeStr = rs.getString("doc_scope");
            KnowledgeVisibilityScope docScope = docScopeStr == null || docScopeStr.isBlank()
                ? null
                : KnowledgeVisibilityScope.valueOf(docScopeStr);
            return new RawCandidate(
                rs.getLong("chunk_id"),
                rs.getLong("knowledge_base_id"),
                rs.getLong("document_id"),
                rs.getInt("chunk_index"),
                rs.getString("section_title"),
                rs.getString("content"),
                rs.getString("doc_title"),
                docScope,
                rs.getString("doc_perm"),
                rs.getLong("doc_owner"),
                rs.getDouble("fts_score")
            );
        }, params.toArray());

        List<KnowledgeCitation> citations = new ArrayList<>();
        int idx = 1;
        for (RawCandidate row : rawRows) {
            if (row.docScope() != null
                && !isVisibleToUser(row.docScope(), row.docPerm(), row.docOwner(), accountId, permissions)) {
                continue;
            }
            KnowledgeBaseEntity kb = kbMap.get(row.kbId());
            if (kb == null) {
                continue;
            }
            double score = row.ftsScore() > 0.0 ? Math.min(1.0, row.ftsScore() + 0.5) : 0.65;
            String snippet = row.content().length() <= 320
                ? row.content()
                : row.content().substring(0, 320) + "...";
            citations.add(new KnowledgeCitation(
                idx++,
                kb.id(),
                kb.name(),
                row.docId(),
                row.docTitle(),
                row.chunkId(),
                row.chunkIndex(),
                row.sectionTitle(),
                snippet,
                Math.round(score * 1000.0) / 1000.0
            ));
            if (citations.size() >= topK) {
                break;
            }
        }
        return citations;
    }

    /**
     * 判断给定可见范围规则是否允许当前用户访问（统一用于知识库级与文档级前置过滤）。
     */
    public static boolean isVisibleToUser(
        KnowledgeVisibilityScope scope,
        String requiredPermission,
        long ownerId,
        long accountId,
        Set<String> permissions
    ) {
        if (scope == null || scope == KnowledgeVisibilityScope.ALL_AI_USERS) {
            return true;
        }
        if (scope == KnowledgeVisibilityScope.OWNER_ONLY) {
            return ownerId == accountId;
        }
        if (scope == KnowledgeVisibilityScope.PERMISSION_REQUIRED) {
            if (requiredPermission == null || requiredPermission.isBlank()) {
                return false;
            }
            return permissions != null && permissions.contains(requiredPermission.trim());
        }
        return false;
    }

    private static KnowledgeBaseEntity mapKb(ResultSet rs, int rowNum) throws SQLException {
        return new KnowledgeBaseEntity(
            rs.getLong("id"),
            rs.getString("kb_code"),
            rs.getString("name"),
            rs.getString("description"),
            rs.getObject("embedding_model_id", Long.class),
            rs.getObject("rerank_model_id", Long.class),
            rs.getObject("embedding_dim", Integer.class),
            rs.getInt("chunk_size"),
            rs.getInt("chunk_overlap"),
            KnowledgeVisibilityScope.valueOf(rs.getString("visibility_scope")),
            rs.getString("required_permission"),
            rs.getBoolean("enabled"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }

    private static KnowledgeDocumentEntity mapDoc(ResultSet rs, int rowNum) throws SQLException {
        String scopeStr = rs.getString("visibility_scope");
        return new KnowledgeDocumentEntity(
            rs.getLong("id"),
            rs.getLong("knowledge_base_id"),
            rs.getString("title"),
            rs.getString("file_name"),
            rs.getString("mime_type"),
            rs.getString("content_sha256"),
            rs.getLong("file_size_bytes"),
            rs.getString("storage_path"),
            rs.getString("raw_text"),
            KnowledgeDocumentStatus.valueOf(rs.getString("status")),
            rs.getString("error_message"),
            rs.getInt("chunk_count"),
            scopeStr == null || scopeStr.isBlank() ? null : KnowledgeVisibilityScope.valueOf(scopeStr),
            rs.getString("required_permission"),
            rs.getLong("created_by"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }

    private static KnowledgeChunkEntity mapChunk(ResultSet rs, int rowNum) throws SQLException {
        return new KnowledgeChunkEntity(
            rs.getLong("id"),
            rs.getLong("knowledge_base_id"),
            rs.getLong("document_id"),
            rs.getInt("chunk_index"),
            rs.getString("section_title"),
            rs.getString("content"),
            rs.getInt("token_estimate"),
            rs.getString("metadata_json"),
            rs.getObject("embedding_dim", Integer.class),
            rs.getObject("created_at", OffsetDateTime.class)
        );
    }

    private record RawCandidate(
        long chunkId,
        long kbId,
        long docId,
        int chunkIndex,
        String sectionTitle,
        String content,
        String docTitle,
        KnowledgeVisibilityScope docScope,
        String docPerm,
        long docOwner,
        double ftsScore
    ) {}
}
