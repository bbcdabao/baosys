package baosys.common.security;

/**
 * 浏览器共享登录令牌 Cookie 名称约定。
 *
 * <p>Cookie 的作用域路径与具体业务路由相关，由认证服务自行通过配置维护，不硬编码在公共安全包中。</p>
 */
public final class TokenCookies {

    /**
     * 访问令牌 Cookie 名称，随业务请求发送并由网关进行认证。
     */
    public static final String ACCESS_COOKIE_NAME = "BAOSYS_ACCESS_TOKEN";

    /**
     * 刷新令牌 Cookie 名称，仅随认证刷新与注销请求发送。
     */
    public static final String REFRESH_COOKIE_NAME = "BAOSYS_REFRESH_TOKEN";

    /**
     * 全站共享 CSRF 令牌 Cookie 名称，由 Manager 统一签发并由各网关无状态校验。
     */
    public static final String CSRF_COOKIE_NAME = "BAOSYS-XSRF-TOKEN";

    /**
     * 浏览器写请求携带掩码 CSRF 令牌的默认请求头名称。
     */
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    /**
     * 表单提交场景的 CSRF 参数名称，与 Spring Security 默认约定一致。
     */
    public static final String CSRF_PARAMETER_NAME = "_csrf";

    private TokenCookies() {}
}
