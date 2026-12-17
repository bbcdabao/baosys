package baosys.manager.app.error;

import baosys.common.api.ApiResponse;
import baosys.common.resource.web.AbstractServletApiExceptionHandler;
import baosys.common.resource.web.ServletTraceFilter;
import baosys.common.web.ApiErrors;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Manager 专有业务错误；通用 HTTP 与 {@link baosys.common.web.BusinessException} 由公共基类处理。
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends AbstractServletApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicate(
        DuplicateKeyException exception,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.warn("Duplicate key conflict after response was committed", exception);
            return null;
        }
        LOG.warn("Unhandled duplicate key conflict", exception);
        return ResponseEntity.status(HttpStatus.CONFLICT).body(
            ApiErrors.response(409, ServletTraceFilter.traceId(request))
        );
    }
}
