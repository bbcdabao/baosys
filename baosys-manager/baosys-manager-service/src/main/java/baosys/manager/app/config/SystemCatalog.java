package baosys.manager.app.config;

import baosys.manager.api.module.responses.SystemDefinition;
import baosys.manager.api.module.responses.SystemDefinition.PermissionDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

/**
 * 启动时加载并校验目录；不依赖数据库，不提供运行时修改入口。
 * @param systems
 */
@ConfigurationProperties("baosys")
public record SystemCatalog(List<SystemDefinition> systems) {
    private static final Pattern SYSTEM_TYPE_PATTERN = Pattern.compile("[A-Z][A-Z0-9_]*");
    private static final Pattern PERMISSION_SEGMENT_PATTERN = Pattern.compile("[A-Za-z0-9._-]+");

    public SystemCatalog {
        if (CollectionUtils.isEmpty(systems)) {
            throw new IllegalArgumentException("baosys.systems must not be empty");
        }
        Set<String> types = new HashSet<>();
        Map<String, String> owners = new HashMap<>();
        var validatedSystems = new ArrayList<SystemDefinition>(systems.size());
        for (int i = 0; i < systems.size(); i++) {
            var system = systems.get(i);
            if (system == null) {
                throw new IllegalArgumentException("baosys.systems[" + i + "] must not be null");
            }
            String type = system.systemType();
            if (type == null || !SYSTEM_TYPE_PATTERN.matcher(type).matches()) {
                throw new IllegalArgumentException(
                    "Invalid system-type in baosys.systems[" + i + "].system-type: '" + type
                        + "' (must match [A-Z][A-Z0-9_]*)"
                );
            }
            if (!types.add(type)) {
                throw new IllegalArgumentException(
                    "Duplicate system-type in baosys.systems[" + i + "].system-type: " + type
                );
            }
            List<PermissionDefinition> permissions =
                system.permissions() == null ? List.of() : system.permissions();
            var copied = new ArrayList<PermissionDefinition>(permissions.size());
            for (int j = 0; j < permissions.size(); j++) {
                var permission = permissions.get(j);
                if (permission == null) {
                    throw new IllegalArgumentException(
                        "Invalid permission in system " + type + " field permissions[" + j + "]: must not be null"
                    );
                }
                String code = permission.code();
                validatePermissionCode(type, j, code);
                String previous = owners.putIfAbsent(code, type);
                if (previous != null) {
                    throw new IllegalArgumentException(
                        "Duplicate permission " + code + " in system " + type
                            + " field permissions[" + j + "].code (already declared in " + previous + ")"
                    );
                }
                copied.add(
                    new PermissionDefinition(
                        code,
                        names(permission.name(), "system " + type + " field permissions[" + j + "].name (" + code + ")")
                    )
                );
            }
            validatedSystems.add(
                new SystemDefinition(
                    type,
                    names(system.name(), "system " + type + " field name"),
                    List.copyOf(copied),
                    system.uiBaseUrl(),
                    system.homePath()
                )
            );
        }
        systems = List.copyOf(validatedSystems);
        if (!types.contains("MGR")) {
            throw new IllegalArgumentException("MGR must be present in baosys.systems");
        }
    }

    private static void validatePermissionCode(String systemType, int index, String code) {
        String location = "system " + systemType + " field permissions[" + index + "].code";
        if (!StringUtils.hasText(code)) {
            throw new IllegalArgumentException("Invalid permission code in " + location + ": must not be blank");
        }
        if (code.contains(",")) {
            throw new IllegalArgumentException(
                "Invalid permission code in " + location + ": '" + code + "' must not contain ','"
            );
        }
        String prefix = systemType + ":";
        if (!code.startsWith(prefix)) {
            throw new IllegalArgumentException(
                "Invalid permission code in " + location + ": '" + code + "' must start with '" + prefix + "'"
            );
        }
        String[] segments = code.substring(prefix.length()).split(":", -1);
        for (String segment : segments) {
            if (!PERMISSION_SEGMENT_PATTERN.matcher(segment).matches()) {
                throw new IllegalArgumentException(
                    "Invalid permission code in " + location + ": '" + code
                        + "' has empty or illegal segment (allowed characters: [A-Za-z0-9._-])"
                );
            }
        }
    }

    /**
     * 校验中英文名称，并复制为不可变映射，防止配置加载后被修改。
     * @param names
     * @param owner
     * @return
     */
    private static Map<String, String> names(Map<String, String> names, String owner) {
        if (
            CollectionUtils.isEmpty(names) ||
            !StringUtils.hasText(names.get("zh-CN")) ||
            !StringUtils.hasText(names.get("en-US"))
        ) {
            throw new IllegalArgumentException("zh-CN and en-US names are required for " + owner);
        }
        return Map.copyOf(names);
    }

    public boolean contains(String systemType) {
        return systems.stream().anyMatch(system -> system.systemType().equals(systemType));
    }

    /**
     * 返回指定系统声明的接口权限，不包含系统入口权限。
     * @param systemType
     * @return
     */
    public Set<String> codes(String systemType) {
        return systems
            .stream()
            .filter(system -> system.systemType().equals(systemType))
            .flatMap(system -> system.permissions().stream())
            .map(PermissionDefinition::code)
            .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 汇总系统入口与接口权限；未知系统直接拒绝。
     * @param type
     * @return
     */
    public Set<String> grantsFor(String type) {
        if (!contains(type)) {
            throw new IllegalArgumentException("Unknown system: " + type);
        }
        var grants = new HashSet<>(codes(type));
        grants.add(type);
        return Set.copyOf(grants);
    }

    /**
     * 签发时过滤未知或已停用的权限；接口写入权限时使用严格校验。
     * @param grants
     * @return
     */
    public Set<String> effectiveGrants(Set<String> grants) {
        var effective = new HashSet<String>();
        for (var system : systems) {
            String entry = system.systemType();
            if (grants.contains(entry)) {
                effective.add(entry);
                system
                    .permissions()
                    .stream()
                    .map(PermissionDefinition::code)
                    .filter(grants::contains)
                    .forEach(effective::add);
            }
        }
        return Set.copyOf(effective);
    }

    /**
     * 写入前校验权限目录归属，并要求接口权限具备对应的系统入口权限。
     * @param grants
     * @return
     */
    public Set<String> validateGrants(Set<String> grants) {
        var normalized = grants == null
            ? Set.<String>of()
            : grants.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        if (!effectiveGrants(normalized).equals(normalized)) {
            throw new IllegalArgumentException(
                "Unknown permission or missing system entry permission"
            );
        }
        return normalized;
    }
}
