package baosys.notes.app;

import baosys.common.web.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * Notes 示例子系统业务异常，直接由公共异常处理器接管。
 */
public class NoteBusinessException extends BusinessException {

    private final HttpStatus status;

    public NoteBusinessException(String code, HttpStatus status, String message) {
        super(status.value(), code, message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
