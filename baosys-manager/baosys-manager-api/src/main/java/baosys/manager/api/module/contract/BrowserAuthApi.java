package baosys.manager.api.module.contract;

import baosys.common.api.ApiResponse;
import baosys.manager.api.module.payloads.BrowserLoginRequest;
import baosys.manager.api.module.responses.BrowserCsrfResponse;
import baosys.manager.api.module.responses.BrowserLoginResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * 浏览器共享登录契约；令牌通过 HttpOnly Cookie 传递，不进入响应正文。
 * BrowserAuthApi
 */
public interface BrowserAuthApi {
    String PREFIX = "/v1/browser-auth";

    @GetMapping(value = "/csrf", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<BrowserCsrfResponse> csrf(
        @CookieValue(name = "BAOSYS-XSRF-TOKEN", required = false) String csrfCookie
    );

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<BrowserLoginResponse>> login(
        @Valid @RequestBody BrowserLoginRequest login,
        @CookieValue(name = "BAOSYS_REFRESH_TOKEN", required = false) String previous
    );

    @PostMapping(value = "/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> refresh(
        @CookieValue(name = "BAOSYS_REFRESH_TOKEN", required = false) String refresh
    );

    @PostMapping(value = "/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<Void>> logout(
        @CookieValue(name = "BAOSYS_REFRESH_TOKEN", required = false) String refresh
    );
}
