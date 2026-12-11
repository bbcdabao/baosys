package baosys.common.gateway.security;

import baosys.common.security.AbstractEndpointAccessProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 网关入口安全策略配置，绑定 {@code baosys.security.gateway} 下的项目扩展属性。
 *
 * <p>路径使用网关接收到的对外请求路径，例如 {@code /api/baosys-manager/v1/users/me}。
 * 网关先匹配公开路径，再按顺序匹配访问规则；规则未指定权限时仅要求登录。
 * 标准 OAuth2 参数由 Spring Boot 自身绑定，不由本类管理。</p>
 */
@ConfigurationProperties("baosys.security.gateway")
public class GatewaySecurityProperties extends AbstractEndpointAccessProperties {

    /**
     * 是否启用浏览器 OAuth2 授权码与 WebSession 续期模式，对应 {@code browser-oauth2-enabled}，默认关闭。
     * 开启后与内部共享 Cookie 模式严格互斥。
     */
    private boolean browserOauth2Enabled = false;

    /**
     * 要清理的完整请求头名，对应 {@code identity-header-names}，不区分大小写。
     * 配置后替换默认列表；空列表表示不按完整头名清理。
     */
    private List<String> identityHeaderNames = new ArrayList<>(
        List.of("UserId", "TenantId", "X-User", "X-Tenant")
    );

    /**
     * 要清理的请求头名前缀，对应 {@code identity-header-prefixes}，不区分大小写。
     * 使用普通前缀（如 X-User-），无需添加通配符。
     * 配置后替换默认列表；空列表表示不按前缀清理。空白项忽略，避免匹配所有头。
     */
    private List<String> identityHeaderPrefixes = new ArrayList<>(
        List.of("X-User-", "X-Tenant-")
    );

    /**
     * 网关 CSRF 校验开关，对应 csrf-enabled，默认关闭。
     */
    private boolean csrfEnabled = false;

    private String csrfPath;
    private String csrfCookieName;

    /**
     * 路径与登录/系统入口权限要求的映射，对应 {@code baosys.security.gateway.access-rules}，默认空列表。
     * 在公开路径之后按列表顺序匹配，首次命中的规则生效。
     * 共享接口的具体路径应放在子系统的宽泛路径之前；permission 为空时仍要求登录。
     * 未匹配任何规则的 {@code /api/**} 请求被拒绝，其他未匹配路径由当前网关安全配置放行。
     * 此列表仅控制访问权限，实际转发地址仍由 Spring Cloud Gateway 路由配置决定。
     */
    private List<RoutePermission> accessRules = new ArrayList<>();

    public boolean isBrowserOauth2Enabled() {
        return browserOauth2Enabled;
    }

    public void setBrowserOauth2Enabled(boolean value) {
        browserOauth2Enabled = value;
    }

    public List<String> getIdentityHeaderNames() {
        return identityHeaderNames;
    }

    public void setIdentityHeaderNames(List<String> value) {
        identityHeaderNames = value;
    }

    public List<String> getIdentityHeaderPrefixes() {
        return identityHeaderPrefixes;
    }

    public void setIdentityHeaderPrefixes(List<String> value) {
        identityHeaderPrefixes = value;
    }

    public boolean isCsrfEnabled() {
        return csrfEnabled;
    }

    public void setCsrfEnabled(boolean value) {
        csrfEnabled = value;
    }

    public String getCsrfPath() {
        return csrfPath;
    }

    public void setCsrfPath(String value) {
        csrfPath = value;
    }

    public String getCsrfCookieName() {
        return csrfCookieName;
    }

    public void setCsrfCookieName(String value) {
        csrfCookieName = value;
    }

    public List<RoutePermission> getAccessRules() {
        return accessRules;
    }

    public void setAccessRules(List<RoutePermission> value) {
        accessRules = value;
    }

    /**
     * 一条网关路径授权规则，对应 {@code baosys.security.gateway.access-rules} 中的一个列表项。
     */
    public static class RoutePermission {

        /**
         * 需要检查权限的对外请求路径模式，对应列表项的 {@code path}。
         * 例如 {@code /api/baosys-manager/**}；每条规则应提供有效路径模式，默认未设置。
         */
        private String path;

        /**
         * 命中该路径时要求的子系统编码，对应列表项的 {@code permission}。
         * 未配置、空字符串或仅含空白字符时，只要求有效登录，不检查系统入口权限。
         * 适用于全局子系统共用接口；下游的 API 权限和数据归属检查仍然生效。
         * 例如 {@code MGR}；约定使用 3～8 个大写字母，配置值即为入口权限。
         * 网关将编码转换为 {@code MGR} 等 authority，与 JWT 中的系统入口权限匹配。
         * 命名由配置维护，不进行格式校验。
         */
        private String permission;

        public String getPath() {
            return path;
        }

        public void setPath(String value) {
            path = value;
        }

        public String getPermission() {
            return permission;
        }

        public void setPermission(String value) {
            permission = value;
        }
    }
}
