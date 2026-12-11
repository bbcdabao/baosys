package baosys.common.security.token;

/**
 * 平台 JWT 签发、校验和权限转换共用的契约常量。
 */
public final class JwtConstants {

    // ---- JWT 头部与声明字段名 ----

    /**
     * 访问令牌的 JWT 类型头（RFC 9068 {@code typ}）。
     */
    public static final String ACCESS_TOKEN_TYPE = "at+jwt";

    /**
     * JWT 中承载业务权限列表的声明名。
     */
    public static final String PERMISSIONS_CLAIM = "permissions";

    /**
     * 稳定账户 ID 声明名，使用正整数的十进制字符串传输。
     */
    public static final String ACCOUNT_ID_CLAIM = "account_id";

    /**
     * 授权客户端标识声明名。
     */
    public static final String CLIENT_ID_CLAIM = "client_id";

    // ---- 平台默认令牌契约值 ----

    /**
     * 平台访问令牌的受众。
     */
    public static final String ACCESS_TOKEN_AUDIENCE = "def";

    /**
     * 平台浏览器客户端的默认标识。
     */
    public static final String BROWSER_CLIENT_ID = "baosys-web";

    private JwtConstants() {}
}
