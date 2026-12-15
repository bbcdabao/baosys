package baosys.ai.app;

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

/**
 * AI 子系统统一业务异常处理器，复用平台通用异常基线并扩展业务专有错误码。
 */
@RestControllerAdvice
public class AiExceptionHandler extends AbstractServletApiExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AiExceptionHandler.class);

    @ExceptionHandler(AiBusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(
        AiBusinessException exception,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.debug(
                "AI business error after response committed, code={}",
                exception.getCode(),
                exception
            );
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
