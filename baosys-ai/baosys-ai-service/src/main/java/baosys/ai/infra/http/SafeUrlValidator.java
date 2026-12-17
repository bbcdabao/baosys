package baosys.ai.infra.http;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.http.HttpStatus;

/**
 * 严格校验模型接口基址与目标服务白名单基址，规范化尾部斜杠并阻断非法协议与凭据注入。
 */
public final class SafeUrlValidator {

    public static final String BROWSER_NATIVE_URI = "browser://web-speech";

    private SafeUrlValidator() {}

    /**
     * 校验并规范化模型接口基址。
     */
    public static String normalizeModelBaseUrl(String rawUrl, ModelProtocol protocol) {
        if (protocol == ModelProtocol.BROWSER_WEB_SPEECH) {
            if (rawUrl == null || rawUrl.isBlank() || BROWSER_NATIVE_URI.equalsIgnoreCase(rawUrl.trim())) {
                return BROWSER_NATIVE_URI;
            }
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                "浏览器原生语音协议基址必须为 " + BROWSER_NATIVE_URI
            );
        }
        return normalizeHttpBaseUrl(rawUrl, "模型接口基址");
    }

    /**
     * 校验并规范化 HTTP/HTTPS 基址（用于目标服务白名单与云端/本地模型端点）。
     */
    public static String normalizeHttpBaseUrl(String rawUrl, String fieldLabel) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_001",
                fieldLabel + "不能为空"
            );
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                fieldLabel + "不是合法的 URL"
            );
        }
        String scheme = uri.getScheme();
        if (scheme == null || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                fieldLabel + "仅允许 http 或 https 协议"
            );
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                fieldLabel + "缺少有效主机名"
            );
        }
        if (uri.getRawUserInfo() != null) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                fieldLabel + "不允许在 URL 中内嵌用户名或密码"
            );
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_002",
                fieldLabel + "不允许包含查询参数或锚点片段"
            );
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
