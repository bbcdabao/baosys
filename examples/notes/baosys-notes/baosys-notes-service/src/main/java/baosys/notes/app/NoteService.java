package baosys.notes.app;

import baosys.notes.api.module.payloads.CreateNoteRequest;
import baosys.notes.api.module.responses.NoteResponse;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 便笺应用服务：按稳定的 {@code account_id} 隔离归属，不查询 Manager 数据库或接口。
 */
@Service
public class NoteService {

    private final JdbcTemplate jdbc;

    public NoteService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public List<NoteResponse> listByOwner(long ownerAccountId) {
        return jdbc.query(
            """
            SELECT id, owner_account_id, title, content, created_at
              FROM demo_note
             WHERE owner_account_id = ?
             ORDER BY id DESC
            """,
            (rs, rowNum) ->
                new NoteResponse(
                    rs.getLong("id"),
                    rs.getLong("owner_account_id"),
                    rs.getString("title"),
                    rs.getString("content"),
                    rs.getObject("created_at", OffsetDateTime.class)
                ),
            ownerAccountId
        );
    }

    @Transactional
    public NoteResponse create(long ownerAccountId, CreateNoteRequest request) {
        String title = request.title().trim();
        String content = request.content() == null ? "" : request.content().trim();
        try {
            return jdbc.queryForObject(
                """
                INSERT INTO demo_note (owner_account_id, title, content)
                VALUES (?, ?, ?)
                RETURNING id, owner_account_id, title, content, created_at
                """,
                (rs, rowNum) ->
                    new NoteResponse(
                        rs.getLong("id"),
                        rs.getLong("owner_account_id"),
                        rs.getString("title"),
                        rs.getString("content"),
                        rs.getObject("created_at", OffsetDateTime.class)
                    ),
                ownerAccountId,
                title,
                content
            );
        } catch (DuplicateKeyException duplicate) {
            throw new NoteBusinessException("NOTE_409_001", HttpStatus.CONFLICT, "便笺标题已存在");
        }
    }
}
