package baosys.ai.app;

import org.springframework.http.HttpStatus;

/**
 * AI 子系统业务异常，携带稳定 HTTP 状态码与业务错误码。
 */
public class AiBusinessException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public AiBusinessException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }
}
