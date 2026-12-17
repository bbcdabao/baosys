package baosys.manager.app.error;

import org.springframework.http.HttpStatus;

/**
 * Manager 业务异常，沿用公共 {@link baosys.common.web.BusinessException} 并保留 {@link HttpStatus} 构造语义。
 */
public class BusinessException extends baosys.common.web.BusinessException {

    private final HttpStatus status;

    public BusinessException(String code, HttpStatus status, String message) {
        super(status.value(), code, message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
