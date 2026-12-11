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

    private TokenCookies() {}
}
