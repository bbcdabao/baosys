package baosys.notes.api.module.contract;

import baosys.common.api.ApiResponse;
import baosys.notes.api.module.payloads.CreateNoteRequest;
import baosys.notes.api.module.responses.NoteResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * DEMO 子系统便笺接口契约。
 */
public interface NoteApi {
    String PREFIX = "/v1/notes";

    @GetMapping
    ApiResponse<List<NoteResponse>> list();

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    ApiResponse<NoteResponse> create(@Valid @RequestBody CreateNoteRequest request);
}
