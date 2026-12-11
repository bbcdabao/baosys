package baosys.common.resource.security;

import baosys.common.security.token.JwtConstants;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * 已验签 Access JWT 的稳定账户标识；不查询会话、不执行授权。
 */
public final class JwtAccountId {
    private static final Pattern DECIMAL_ID = Pattern.compile("[1-9][0-9]{0,18}");

    private JwtAccountId() {}

    /**
     * 读取 1 至 Long.MAX_VALUE 范围内的十进制字符串，不接受数字类型或非规范表示。
     * 仅供需要账户身份的业务显式调用；旧令牌缺失声明时要求刷新或重登，绝不回退到 sub。
     * @param jwt 由资源服务器完成签名及标准声明校验的 Access JWT
     * @throws InvalidBearerTokenException 声明缺失或不符合契约
     */
    public static long require(Jwt jwt) {
        Object claim = jwt.getClaims().get(JwtConstants.ACCOUNT_ID_CLAIM);
        if (claim instanceof String value && DECIMAL_ID.matcher(value).matches()) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                // 超出 BIGINT 范围，与其他非法声明使用相同认证错误。
            }
        }
        throw new InvalidBearerTokenException(
            "Missing or invalid account_id; refresh the access token or sign in again"
        );
    }
}
