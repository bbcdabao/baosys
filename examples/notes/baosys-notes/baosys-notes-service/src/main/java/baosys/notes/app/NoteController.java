package baosys.notes.app;

import baosys.common.api.ApiResponse;
import baosys.common.resource.security.JwtAccountId;
import baosys.common.web.TraceIds;
import baosys.notes.api.module.contract.NoteApi;
import baosys.notes.api.module.payloads.CreateNoteRequest;
import baosys.notes.api.module.responses.NoteResponse;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(NoteApi.PREFIX)
public class NoteController implements NoteApi {

    private final NoteService noteService;

    public NoteController(NoteService noteService) {
        this.noteService = noteService;
    }

    @Override
    @PreAuthorize("hasAuthority('DEMO:note:list')")
    public ApiResponse<List<NoteResponse>> list() {
        return ApiResponse.success(noteService.listByOwner(currentAccountId()), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('DEMO:note:create')")
    public ApiResponse<NoteResponse> create(CreateNoteRequest request) {
        return ApiResponse.success(
            noteService.create(currentAccountId(), request),
            TraceIds.current()
        );
    }

    private static long currentAccountId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth && jwtAuth.getToken() != null) {
            return JwtAccountId.require(jwtAuth.getToken());
        }
        throw new InvalidBearerTokenException("Missing verified JWT principal");
    }
}
