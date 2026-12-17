package baosys.common.resource.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.lang.reflect.Method;
import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

class AbstractServletApiExceptionHandlerTest {

    private MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new Endpoints())
            .setControllerAdvice(new Errors())
            .addFilters(new ServletTraceFilter())
            .build();
    }

    @Test
    void preservesHttpStatusHeadersAndTraceWithoutLeakingDetails() throws Exception {
        mvc.perform(get("/required").header("X-Trace-Id", "contract"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.traceId").value("contract"))
            .andExpect(header().string("X-Trace-Id", "contract"));
        mvc.perform(post("/required"))
            .andExpect(status().isMethodNotAllowed())
            .andExpect(header().exists("Allow"))
            .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post("/json").contentType("text/plain").content("secret"))
            .andExpect(status().isUnsupportedMediaType())
            .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
        mvc.perform(post("/json").contentType("application/json").content("{secret"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(get("/missing"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(get("/failure"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("服务器内部错误"));
        mvc.perform(get("/illegal-arg"))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.message").value("服务器内部错误"));
        mvc.perform(get("/busy"))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
    }

    @Test
    void exposesSafeValidationMessagesForBeanValidationErrors() throws Exception {
        mvc.perform(get("/invalid-body").header("X-Trace-Id", "val-body"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.message").value("账户名称不能为空；默认子系统不能为空"))
            .andExpect(jsonPath("$.traceId").value("val-body"));

        mvc.perform(get("/invalid-constraint").header("X-Trace-Id", "val-constraint"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.message").value("页码不能小于 0"))
            .andExpect(jsonPath("$.traceId").value("val-constraint"));
    }

    @Test
    void mapsSharedBusinessExceptionWithTraceId() throws Exception {
        mvc.perform(get("/business").header("X-Trace-Id", "biz-409"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("DEMO_409_001"))
            .andExpect(jsonPath("$.message").value("名称已存在"))
            .andExpect(jsonPath("$.traceId").value("biz-409"));
    }

    @RestControllerAdvice
    static class Errors extends AbstractServletApiExceptionHandler {}

    @RestController
    static class Endpoints {
        @GetMapping("/required")
        String required(@RequestParam String value) {
            return value;
        }

        @PostMapping(value = "/json", consumes = "application/json")
        Object json(@RequestBody java.util.Map<?, ?> body) {
            return body;
        }

        @GetMapping("/missing")
        void missing() {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "secret");
        }

        @GetMapping("/failure")
        void failure() {
            throw new IllegalStateException("password=secret");
        }

        @GetMapping("/illegal-arg")
        void illegalArg() {
            throw new IllegalArgumentException("internal invariant violation");
        }

        @GetMapping("/invalid-body")
        void invalidBody() throws Exception {
            Method method = Endpoints.class.getDeclaredMethod("required", String.class);
            BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "req");
            binding.addError(new FieldError("req", "name", "账户名称不能为空"));
            binding.addError(new FieldError("req", "name", "账户名称不能为空"));
            binding.addError(new FieldError("req", "defaultSystemType", "默认子系统不能为空"));
            throw new MethodArgumentNotValidException(new MethodParameter(method, 0), binding);
        }

        @GetMapping("/invalid-constraint")
        void invalidConstraint() {
            @SuppressWarnings("unchecked")
            ConstraintViolation<Object> violation = mock(ConstraintViolation.class);
            when(violation.getMessage()).thenReturn("页码不能小于 0");
            Set<ConstraintViolation<?>> violations = new LinkedHashSet<>();
            violations.add(violation);
            throw new ConstraintViolationException(violations);
        }

        @GetMapping("/busy")
        void busy() {
            throw new java.util.concurrent.RejectedExecutionException("full");
        }

        @GetMapping("/business")
        void business() {
            throw new baosys.common.web.BusinessException(409, "DEMO_409_001", "名称已存在");
        }
    }
}
