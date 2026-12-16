package baosys.manager.api.module.responses;

/**
 * 浏览器 CSRF 令牌响应，字段结构与 Spring Security 默认 CsrfToken 序列化格式保持一致。
 *
 * @param headerName 前端写请求应携带的请求头名（如 X-XSRF-TOKEN）
 * @param parameterName 表单提交场景的字段名（如 _csrf）
 * @param token 经 BREACH XOR 掩码处理后的令牌值
 */
public record BrowserCsrfResponse(String headerName, String parameterName, String token) {}
