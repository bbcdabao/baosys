package baosys.ai.infra.outbound;

import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 出站配置服务级静态请求头（如外部 API Key / Authorization）加密托管与掩码服务，
 * 同时提供允许路径前缀 JSON 编解码工具。
 */
@Service
public class OutboundStaticHeaderService {

    private static final int MAX_HEADERS = 20;
    private static final Pattern HEADER_NAME_PATTERN = Pattern.compile("^[A-Za-z0-9!#$%&'*+.^_`|~-]+$");
    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {};

    private final AesGcmCryptoService cryptoService;
    private final ObjectMapper objectMapper;

    public OutboundStaticHeaderService(
        AesGcmCryptoService cryptoService,
        ObjectMapper objectMapper
    ) {
        this.cryptoService = cryptoService;
        this.objectMapper = objectMapper;
    }

    /**
     * 校验、加密静态请求头并生成对应的脱敏掩码。
     */
    public EncryptedStaticHeaders encryptAndMask(Map<String, String> rawHeaders) {
        if (rawHeaders == null || rawHeaders.isEmpty()) {
            return EncryptedStaticHeaders.empty();
        }
        Map<String, String> cleaned = new LinkedHashMap<>();
        Map<String, String> masks = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : rawHeaders.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String value = entry.getValue() == null ? "" : entry.getValue().trim();
            if (key.isEmpty() && value.isEmpty()) {
                continue;
            }
            if (key.isEmpty() || !HEADER_NAME_PATTERN.matcher(key).matches()) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_116",
                    "静态请求头名称格式不合法: " + key
                );
            }
            if (value.isEmpty()) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_116",
                    "静态请求头的值不能为空: " + key
                );
            }
            if (containsLineBreak(value)) {
                throw new AiBusinessException(
                    HttpStatus.BAD_REQUEST,
                    "AI_400_116",
                    "静态请求头的值不允许包含换行符: " + key
                );
            }
            cleaned.put(key, value);
            masks.put(key, maskHeaderValue(value));
        }
        if (cleaned.isEmpty()) {
            return EncryptedStaticHeaders.empty();
        }
        if (cleaned.size() > MAX_HEADERS) {
            throw new AiBusinessException(
                HttpStatus.BAD_REQUEST,
                "AI_400_116",
                "服务级静态请求头最多允许配置 " + MAX_HEADERS + " 项"
            );
        }
        String plainJson = objectMapper.writeValueAsString(cleaned);
        String ciphertext = cryptoService.encrypt(plainJson);
        String maskJson = objectMapper.writeValueAsString(masks);
        return new EncryptedStaticHeaders(ciphertext, maskJson, Collections.unmodifiableMap(masks));
    }

    /**
     * 解密服务级静态请求头（仅供出站 HTTP 执行阶段瞬时使用，严禁打印返回值）。
     */
    public Map<String, String> decryptHeaders(String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return Map.of();
        }
        String plainJson = cryptoService.decrypt(ciphertext);
        if (plainJson == null || plainJson.isBlank()) {
            return Map.of();
        }
        Map<String, String> parsed = objectMapper.readValue(plainJson, STRING_MAP_TYPE);
        return parsed == null ? Map.of() : new LinkedHashMap<>(parsed);
    }

    /**
     * 解析数据库中保存的脱敏掩码 Map。
     */
    public Map<String, String> parseMaskMap(String maskJson) {
        if (maskJson == null || maskJson.isBlank()) {
            return Map.of();
        }
        Map<String, String> parsed = objectMapper.readValue(maskJson, STRING_MAP_TYPE);
        return parsed == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(parsed));
    }

    /**
     * 序列化允许路径前缀列表为 JSON。
     */
    public String serializeAllowedPathPrefixes(List<String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) {
            return "[]";
        }
        return objectMapper.writeValueAsString(prefixes);
    }

    /**
     * 反序列化允许路径前缀 JSON。
     */
    public List<String> parseAllowedPathPrefixes(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<String> parsed = objectMapper.readValue(json, STRING_LIST_TYPE);
        return parsed == null ? List.of() : List.copyOf(parsed);
    }

    private String maskHeaderValue(String value) {
        int spaceIdx = value.indexOf(' ');
        if (spaceIdx > 0 && spaceIdx < value.length() - 1) {
            String scheme = value.substring(0, spaceIdx);
            String credential = value.substring(spaceIdx + 1).trim();
            return scheme + " " + cryptoService.maskSecret(credential);
        }
        return cryptoService.maskSecret(value);
    }

    private static boolean containsLineBreak(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '\r' || ch == '\n') {
                return true;
            }
        }
        return false;
    }

    /**
     * 加密后的静态请求头密文与脱敏掩码结果。
     */
    public record EncryptedStaticHeaders(
        String ciphertext,
        String maskJson,
        Map<String, String> maskMap
    ) {

        public static EncryptedStaticHeaders empty() {
            return new EncryptedStaticHeaders(null, "{}", Map.of());
        }
    }
}
