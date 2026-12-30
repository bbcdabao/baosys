package baosys.ai.infra.outbound;

import baosys.ai.app.error.AiBusinessException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * AI 出站路径安全护栏：规范化上下文/探活/前缀路径，并在运行时强制拦截内部控制面禁区与越权前缀。
 */
public final class OutboundPathGuard {

    private static final List<String> GLOBAL_BLOCKED_PREFIXES = List.of(
        "/actuator",
        "/internal",
        "/oauth2",
        "/.well-known"
    );

    private OutboundPathGuard() {}

    /**
     * 规范化可选上下文路径（如 {@code /baosys-manager}）；留空返回 {@code null}。
     */
    public static String normalizeContextPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String trimmed = rawPath.trim();
        validateRawPathChars(trimmed, "上下文路径", false);
        while (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if ("/".equals(trimmed)) {
            return null;
        }
        return trimmed;
    }

    /**
     * 规范化可选探活路径（允许查询串，仅用于管理端连通性测试）；留空返回 {@code null}。
     */
    public static String normalizeHealthCheckPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return null;
        }
        String trimmed = rawPath.trim();
        validateRawPathChars(trimmed, "探活路径", true);
        return trimmed;
    }

    /**
     * 校验并去重规范化允许路径前缀列表。
     */
    public static List<String> normalizeAllowedPathPrefixes(List<String> rawPrefixes) {
        if (rawPrefixes == null || rawPrefixes.isEmpty()) {
            return List.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawPrefixes) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String trimmed = raw.trim();
            validateRawPathChars(trimmed, "允许路径前缀", false);
            if (trimmed.length() > 1 && trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            if (isGlobalBlocked(trimmed)) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_115",
                    "允许路径前缀不能包含受保护的内部控制面路径: " + trimmed
                );
            }
            normalized.add(trimmed);
        }
        return new ArrayList<>(normalized);
    }

    /**
     * 对已拼装基址的完整请求 URL 提取相对业务路径并执行安全护栏校验。
     */
    public static void validateResolvedUrl(
        String resolvedUrl,
        String resolvedBaseUrl,
        List<String> allowedPathPrefixes,
        String serviceCode
    ) {
        if (resolvedUrl == null || resolvedBaseUrl == null || !resolvedUrl.startsWith(resolvedBaseUrl)) {
            throw new AiBusinessException(
                HttpStatus.FORBIDDEN,
                "AI_403_102",
                "出站请求地址偏离已解析的目标服务基址"
            );
        }
        String relative = resolvedUrl.substring(resolvedBaseUrl.length());
        if (relative.isEmpty()) {
            relative = "/";
        }
        validateBusinessPath(relative, allowedPathPrefixes, serviceCode);
    }

    /**
     * 校验业务出站请求路径（模板步骤、工作流 http_api、小组件远程选项）是否符合安全禁区与前缀白名单。
     */
    public static void validateBusinessPath(
        String rawPath,
        List<String> allowedPathPrefixes,
        String serviceCode
    ) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new AiBusinessException(HttpStatus.BAD_REQUEST, "AI_400_105", "请求路径不能为空");
        }
        String trimmed = rawPath.trim();
        validateRawPathChars(trimmed, "请求路径", true);

        int queryIdx = trimmed.indexOf('?');
        String pathOnly = queryIdx >= 0 ? trimmed.substring(0, queryIdx) : trimmed;
        String decoded = decodePathSafely(pathOnly);
        if (decoded.contains("..") || decoded.contains("\\") || containsControlOrWhitespace(decoded)) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_115",
                "出站请求路径包含非法字符或路径穿越序列"
            );
        }

        String collapsed = collapseSlashes(decoded);
        if (isGlobalBlocked(collapsed)) {
            throw new AiBusinessException(
                HttpStatus.FORBIDDEN,
                "AI_403_102",
                "出站安全护栏已拦截受保护的内部控制面路径: " + collapsed
            );
        }

        if (allowedPathPrefixes != null && !allowedPathPrefixes.isEmpty()) {
            boolean matched = false;
            for (String prefix : allowedPathPrefixes) {
                if (matchesPrefix(collapsed, prefix)) {
                    matched = true;
                    break;
                }
            }
            if (!matched) {
                throw new AiBusinessException(
                    HttpStatus.FORBIDDEN,
                    "AI_403_103",
                    "出站请求路径不在服务 " + serviceCode + " 的允许路径前缀白名单内: " + collapsed
                );
            }
        }
    }

    /**
     * 判断规范化路径是否命中任意全局禁区（兼容直接路径与挂载在 context-path 后的子段）。
     */
    private static boolean isGlobalBlocked(String normalizedPath) {
        String lower = normalizedPath.toLowerCase(Locale.ROOT);
        for (String blocked : GLOBAL_BLOCKED_PREFIXES) {
            if (matchesPrefix(lower, blocked)
                || lower.contains(blocked + "/")
                || lower.endsWith(blocked)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesPrefix(String path, String prefix) {
        if (prefix == null || prefix.isBlank()) {
            return false;
        }
        String cleanPrefix = prefix.trim();
        if ("/".equals(cleanPrefix)) {
            return path.startsWith("/");
        }
        if (cleanPrefix.endsWith("/")) {
            return path.startsWith(cleanPrefix);
        }
        return path.equals(cleanPrefix) || path.startsWith(cleanPrefix + "/");
    }

    private static void validateRawPathChars(String trimmed, String label, boolean allowQuery) {
        if (!trimmed.startsWith("/")) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                label + "必须以 / 开头"
            );
        }
        if (trimmed.contains("..")
            || trimmed.contains("\\")
            || trimmed.contains("://")
            || trimmed.contains("#")
            || (!allowQuery && trimmed.contains("?"))) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                label + "包含非法路径序列"
            );
        }
        if (containsControlOrWhitespace(trimmed)) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                label + "不允许包含空白或控制字符"
            );
        }
    }

    private static String decodePathSafely(String path) {
        try {
            // URLDecoder 会将 + 视作空格，此处仅解码 %XX 序列，避免误伤路径中的 +。
            return URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_105",
                "请求路径包含非法 URL 编码"
            );
        }
    }

    private static String collapseSlashes(String path) {
        StringBuilder sb = new StringBuilder(path.length());
        boolean prevSlash = false;
        for (int i = 0; i < path.length(); i++) {
            char ch = path.charAt(i);
            if (ch == '/') {
                if (!prevSlash) {
                    sb.append(ch);
                    prevSlash = true;
                }
            } else {
                sb.append(ch);
                prevSlash = false;
            }
        }
        return sb.toString();
    }

    private static boolean containsControlOrWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || Character.isISOControl(ch)) {
                return true;
            }
        }
        return false;
    }
}
