package baosys.common.security;

import java.util.ArrayList;
import java.util.List;
import org.springframework.util.StringUtils;

/**
 * 网关与资源服务共用的路径访问配置基类，具体配置前缀由子类决定。
 */
public abstract class AbstractEndpointAccessProperties {

    /**
     * 无需登录即可访问的路径模式，对应 {@code permit-all-paths}，默认空列表。
     * 例如 {@code /actuator/health/**}；支持对应 Spring Security 路径匹配器的模式。
     * 优先于后续的认证和授权规则，重叠时以公开规则为准。
     * 此处仅放开路径授权，不代表跳过所有安全过滤器，也不会自动豁免网关 CSRF 校验。
     */
    private List<String> permitAllPaths = new ArrayList<>();

    public List<String> getPermitAllPaths() {
        return permitAllPaths;
    }

    public void setPermitAllPaths(List<String> value) {
        permitAllPaths = value;
    }

    /**
     * 校验并规范化 {@code permit-all-paths}，拒绝空白项并去除首尾空白。
     */
    public List<String> normalizedPermitAllPaths(String propertyName) {
        if (permitAllPaths == null) {
            return new ArrayList<>();
        }
        var normalized = new ArrayList<String>(permitAllPaths.size());
        for (String raw : permitAllPaths) {
            if (!StringUtils.hasText(raw)) {
                throw new IllegalArgumentException(propertyName + " entries must not be blank");
            }
            normalized.add(raw.trim());
        }
        return normalized;
    }
}
