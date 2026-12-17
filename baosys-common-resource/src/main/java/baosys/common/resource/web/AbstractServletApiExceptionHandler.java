package baosys.common.resource.web;

import baosys.common.api.ApiResponse;
import baosys.common.web.ApiErrors;
import baosys.common.web.BusinessException;
import baosys.common.web.TraceIds;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.util.StringUtils;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Servlet / MVC 通用异常映射基类。业务 Advice 继承此类，仅添加业务专有异常。
 * 保留框架提供的状态与 Allow 等响应头，不向客户端回传内部异常详情；
 * 仅针对显式声明的参数校验约束提取可读提示，未分类的内部运行时异常按 500 处理。
 */
public abstract class AbstractServletApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractServletApiExceptionHandler.class);

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
        MethodArgumentNotValidException ex,
        HttpHeaders headers,
        HttpStatusCode status,
        WebRequest request
    ) {
        if (isCommitted(request)) {
            LOG.debug("Validation failed after response was committed", ex);
            return null;
        }
        Set<String> messages = new LinkedHashSet<>();
        for (ObjectError error : ex.getBindingResult().getAllErrors()) {
            if (StringUtils.hasText(error.getDefaultMessage())) {
                messages.add(error.getDefaultMessage().trim());
            }
        }
        String message = formatValidationMessages(messages);
        LOG.debug("Request body validation failed: {}", message);
        return new ResponseEntity<>(
            ApiResponse.failure("VALIDATION_ERROR", message, resolveTraceId(request)),
            headers,
            HttpStatus.BAD_REQUEST
        );
    }

    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
        HandlerMethodValidationException ex,
        HttpHeaders headers,
        HttpStatusCode status,
        WebRequest request
    ) {
        if (isCommitted(request)) {
            LOG.debug("Method parameter validation failed after response was committed", ex);
            return null;
        }
        Set<String> messages = new LinkedHashSet<>();
        for (var result : ex.getParameterValidationResults()) {
            for (MessageSourceResolvable error : result.getResolvableErrors()) {
                if (StringUtils.hasText(error.getDefaultMessage())) {
                    messages.add(error.getDefaultMessage().trim());
                }
            }
        }
        String message = formatValidationMessages(messages);
        LOG.debug("Method parameter validation failed: {}", message);
        return new ResponseEntity<>(
            ApiResponse.failure("VALIDATION_ERROR", message, resolveTraceId(request)),
            headers,
            HttpStatus.BAD_REQUEST
        );
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
        Exception ex,
        Object body,
        HttpHeaders headers,
        HttpStatusCode status,
        WebRequest request
    ) {
        if (isCommitted(request)) {
            return null;
        }
        String traceId = resolveTraceId(request);
        if (status.is5xxServerError()) {
            LOG.error("HTTP request failed, status={}", status.value(), ex);
        }
        return new ResponseEntity<>(ApiErrors.response(status.value(), traceId), headers, status);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(
        BusinessException ex,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.debug("Business error after response was committed, code={}", ex.getCode(), ex);
            return null;
        }
        return ResponseEntity.status(ex.getStatusCode()).body(
            ApiResponse.failure(ex.getCode(), ex.getMessage(), ServletTraceFilter.traceId(request))
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> invalid(
        ConstraintViolationException ex,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.debug("Validation failed after response was committed", ex);
            return null;
        }
        Set<String> messages = new LinkedHashSet<>();
        for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
            if (StringUtils.hasText(violation.getMessage())) {
                messages.add(violation.getMessage().trim());
            }
        }
        String message = formatValidationMessages(messages);
        LOG.debug("Constraint validation failed: {}", message);
        return ResponseEntity.badRequest().body(
            ApiResponse.failure("VALIDATION_ERROR", message, ServletTraceFilter.traceId(request))
        );
    }

    @ExceptionHandler(RejectedExecutionException.class)
    public ResponseEntity<ApiResponse<Void>> overloaded(
        RejectedExecutionException ex,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.warn("Task rejected after response was committed", ex);
            return null;
        }
        LOG.warn("Task rejected", ex);
        return ResponseEntity.status(503).body(ApiErrors.response(503, ServletTraceFilter.traceId(request)));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> unexpected(
        Exception ex,
        HttpServletRequest request,
        HttpServletResponse response
    ) {
        if (response.isCommitted()) {
            LOG.error("Request failed after response was committed", ex);
            return null;
        }
        // 保留 Spring Security 的 Bearer challenge 与 insufficient_scope 语义。
        if (ex instanceof AccessDeniedException denied) {
            throw denied;
        }
        if (ex instanceof AuthenticationException failed) {
            throw failed;
        }
        String traceId = ServletTraceFilter.traceId(request);
        ResponseStatus responseStatus = AnnotatedElementUtils.findMergedAnnotation(ex.getClass(), ResponseStatus.class);
        if (responseStatus != null) {
            HttpStatus status = responseStatus.code();
            if (status.is5xxServerError()) {
                LOG.error("Request failed, status={}", status.value(), ex);
            }
            return ResponseEntity.status(status).body(ApiErrors.response(status.value(), traceId));
        }
        LOG.error("Request failed", ex);
        return ResponseEntity.internalServerError().body(ApiErrors.response(500, traceId));
    }

    private static boolean isCommitted(WebRequest request) {
        return request instanceof ServletWebRequest servlet
            && servlet.getResponse() != null
            && servlet.getResponse().isCommitted();
    }

    private static String resolveTraceId(WebRequest request) {
        if (request instanceof ServletWebRequest servlet) {
            return ServletTraceFilter.traceId(servlet.getRequest());
        }
        return TraceIds.current();
    }

    private static String formatValidationMessages(Set<String> messages) {
        if (messages.isEmpty()) {
            return ApiErrors.response(400, "").message();
        }
        return String.join("；", messages);
    }
}
