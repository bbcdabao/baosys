package baosys.notes.app;

import baosys.common.api.ApiResponse;
import baosys.common.resource.web.AbstractServletApiExceptionHandler;
import baosys.common.resource.web.ServletTraceFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class NotesExceptionHandler extends AbstractServletApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(NotesExceptionHandler.class);

    @ExceptionHandler(NoteBusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(
        NoteBusinessException exception,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.debug("Business error after response was committed, code={}", exception.getCode(), exception);
            return null;
        }
        return ResponseEntity.status(exception.getStatus()).body(
            ApiResponse.failure(
                exception.getCode(),
                exception.getMessage(),
                ServletTraceFilter.traceId(request)
            )
        );
    }
}
