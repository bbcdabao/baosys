package baosys.common.web;

/**
 * 跨子系统通用的业务异常基类，携带 HTTP 状态码与稳定业务错误码（零 Spring Web 依赖）。
 */
public class BusinessException extends RuntimeException {

    private final int statusCode;
    private final String code;

    public BusinessException(int statusCode, String code, String message) {
        super(message);
        this.statusCode = statusCode;
        this.code = code;
    }

    public BusinessException(int statusCode, String code, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
        this.code = code;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public String getCode() {
        return code;
    }
}
