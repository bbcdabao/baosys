package baosys.manager.app.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import baosys.common.resource.web.ServletTraceFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class GlobalExceptionHandlerTest {

    private MockMvc mvc;
    private GlobalExceptionHandler handler;

    @BeforeEach
    void setup() {
        handler = new GlobalExceptionHandler();
        mvc = MockMvcBuilders.standaloneSetup(new Endpoints())
            .setControllerAdvice(handler)
            .addFilters(new ServletTraceFilter())
            .build();
    }

    @Test
    void returnsBusinessErrorWithRequestTraceId() throws Exception {
        mvc.perform(get("/business").header("X-Trace-Id", "biz-trace"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("USER_409_001"))
            .andExpect(jsonPath("$.message").value("账户名称已存在"))
            .andExpect(jsonPath("$.traceId").value("biz-trace"));
    }

    @Test
    void mapsUnhandledDuplicateKeyToGenericConflict() throws Exception {
        mvc.perform(get("/duplicate").header("X-Trace-Id", "dup-trace"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONFLICT"))
            .andExpect(jsonPath("$.message").value("请求资源已存在"))
            .andExpect(jsonPath("$.traceId").value("dup-trace"));
    }

    @Test
    void skipsBodyWhenResponseAlreadyCommitted() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setCommitted(true);

        assertThat(
            handler.handleBusiness(
                new BusinessException("USER_400_001", HttpStatus.BAD_REQUEST, "账户名称不能为空"),
                request,
                response
            )
        ).isNull();
        assertThat(
            handler.handleDuplicate(new DuplicateKeyException("any_constraint"), request, response)
        ).isNull();
    }

    @RestController
    static class Endpoints {

        @GetMapping("/business")
        void business() {
            throw new BusinessException("USER_409_001", HttpStatus.CONFLICT, "账户名称已存在");
        }

        @GetMapping("/duplicate")
        void duplicate() {
            throw new DuplicateKeyException("uk_other_table_key");
        }
    }
}
