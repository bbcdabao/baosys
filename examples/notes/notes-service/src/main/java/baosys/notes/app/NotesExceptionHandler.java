package baosys.notes.app;

import baosys.common.api.ApiResponse;
import baosys.common.resource.web.AbstractServletApiExceptionHandler;
import baosys.common.web.TraceIds;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class NotesExceptionHandler extends AbstractServletApiExceptionHandler {

    @ExceptionHandler(NoteBusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(NoteBusinessException exception) {
        return ResponseEntity.status(exception.getStatus()).body(
            ApiResponse.failure(exception.getCode(), exception.getMessage(), TraceIds.current())
        );
    }
}
