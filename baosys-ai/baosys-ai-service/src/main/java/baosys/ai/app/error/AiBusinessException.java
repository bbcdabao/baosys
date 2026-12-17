package baosys.ai.app.error;

import baosys.common.web.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * AI 子系统业务异常，继承公共 {@link BusinessException} 并保留 {@link HttpStatus} 构造语义。
 */
public class AiBusinessException extends BusinessException {

    private final HttpStatus status;

    public AiBusinessException(HttpStatus status, String code, String message) {
        super(status.value(), code, message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
