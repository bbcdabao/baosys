package baosys.ai.infra.template;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.common.web.TraceIds;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 下游出站 HTTP 模板执行器：严格使用出站配置寻址结果，按认证模式透传当前用户 JWT 或注入服务级加密静态头，
 * 按响应协议判定业务成败，并自动记录全量脱敏审计日志。
 */
@Component
public class TargetApiExecutor implements DisposableBean {

    private static final int MAX_RAW_PREVIEW_LEN = 2000;
    private static final int MAX_ERROR_LEN = 500;
    private static final int MAX_CACHED_CLIENTS = 32;
    private static final Duration SHARED_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final InvocationAuditRepository auditRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient sharedHttpClient;
    private final Map<Integer, RestClient> clientCache = new ConcurrentHashMap<>();

    public TargetApiExecutor(InvocationAuditRepository auditRepository, ObjectMapper objectMapper) {
        this.auditRepository = auditRepository;
        this.objectMapper = objectMapper;
        this.sharedHttpClient = HttpClient.newBuilder()
            .connectTimeout(SHARED_CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    @Override
    public void destroy() {
        clientCache.clear();
        sharedHttpClient.close();
    }

    public TargetExecutionResult execute(ExecutionCommand command) {
        long startedAt = System.nanoTime();
        String traceId = TraceIds.current();
        RestClient client = resolveClient(command.timeoutMs());

        Integer httpStatus = null;
        boolean success = false;
        String bizCode = null;
        String errorMessage = null;
        String rawBody = null;
        Object extracted = null;

        TargetResponseProtocol protocol = command.effectiveResponseProtocol();
        Map<String, String> effectiveStaticHeaders = command.authMode() == TargetAuthMode.STATIC_HEADER
            && command.staticHeaders() != null
            ? command.staticHeaders()
            : Map.of();

        try {
            RestClient.RequestBodySpec spec = client
                .method(toSpringMethod(command.rendered().method()))
                .uri(URI.create(command.rendered().resolvedUrl()));

            if (traceId != null && !traceId.isBlank()) {
                spec.header("X-Trace-Id", traceId);
            }
            Set<String> staticHeaderNamesLower = new LinkedHashSet<>();
            for (String key : effectiveStaticHeaders.keySet()) {
                staticHeaderNamesLower.add(key.toLowerCase(Locale.ROOT));
            }
            for (Map.Entry<String, String> header : command.rendered().headers().entrySet()) {
                if (!staticHeaderNamesLower.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                    spec.header(header.getKey(), header.getValue());
                }
            }
            if (command.authMode() == TargetAuthMode.USER_JWT_PASSTHROUGH
                && command.bearerToken() != null
                && !command.bearerToken().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + command.bearerToken());
            } else if (command.authMode() == TargetAuthMode.STATIC_HEADER) {
                for (Map.Entry<String, String> header : effectiveStaticHeaders.entrySet()) {
                    spec.header(header.getKey(), header.getValue());
                }
            }

            ResponseEntity<String> response;
            if (command.rendered().body() != null && supportsBody(command.rendered().method())) {
                spec.contentType(MediaType.APPLICATION_JSON);
                response = spec.body(command.rendered().body()).retrieve().toEntity(String.class);
            } else {
                response = spec.retrieve().toEntity(String.class);
            }

            httpStatus = response.getStatusCode().value();
            rawBody = response.getBody();
            ApiOutcome outcome = inspectBody(rawBody, protocol, command.successCodes());
            bizCode = outcome.code();
            success = response.getStatusCode().is2xxSuccessful() && outcome.businessSuccess();
            if (!success) {
                errorMessage = outcome.message() != null
                    ? outcome.message()
                    : "下游业务接口返回失败状态";
            }
            extracted = JsonPathExtractor.extract(objectMapper, rawBody, command.responseExtractPath());
        } catch (RestClientResponseException ex) {
            httpStatus = ex.getStatusCode().value();
            rawBody = ex.getResponseBodyAsString();
            ApiOutcome outcome = inspectBody(rawBody, protocol, command.successCodes());
            bizCode = outcome.code();
            errorMessage = truncate(
                outcome.message() != null ? outcome.message() : ex.getMessage(),
                MAX_ERROR_LEN
            );
            extracted = JsonPathExtractor.extract(objectMapper, rawBody, command.responseExtractPath());
        } catch (RuntimeException ex) {
            errorMessage = truncate(ex.getMessage(), MAX_ERROR_LEN);
        }

        int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
        Long auditId = recordAudit(
            command,
            effectiveStaticHeaders,
            traceId,
            httpStatus,
            success,
            bizCode,
            errorMessage,
            latencyMs
        );

        return new TargetExecutionResult(
            httpStatus,
            success,
            bizCode,
            extracted,
            truncate(rawBody, MAX_RAW_PREVIEW_LEN),
            errorMessage,
            latencyMs,
            auditId
        );
    }

    /**
     * 安全拉取只读下游 JSON（专供对话小组件动态加载选项列表/权限树使用，不写入业务操作审计日志）。
     */
    public String fetchReadOnlyJson(
        HttpMethodType method,
        String resolvedUrl,
        TargetAuthMode authMode,
        String bearerToken,
        int timeoutMs
    ) {
        return fetchReadOnlyJson(method, resolvedUrl, authMode, bearerToken, Map.of(), timeoutMs);
    }

    /**
     * 安全拉取只读下游 JSON（支持用户 JWT 透传与服务级静态头认证）。
     */
    public String fetchReadOnlyJson(
        HttpMethodType method,
        String resolvedUrl,
        TargetAuthMode authMode,
        String bearerToken,
        Map<String, String> staticHeaders,
        int timeoutMs
    ) {
        HttpMethodType effectiveMethod = method == null ? HttpMethodType.GET : method;
        if (effectiveMethod != HttpMethodType.GET) {
            return null;
        }
        RestClient client = resolveClient(timeoutMs);
        String traceId = TraceIds.current();
        RestClient.RequestBodySpec spec = client
            .method(HttpMethod.GET)
            .uri(URI.create(resolvedUrl));
        if (traceId != null && !traceId.isBlank()) {
            spec.header("X-Trace-Id", traceId);
        }
        if (authMode == TargetAuthMode.USER_JWT_PASSTHROUGH
            && bearerToken != null
            && !bearerToken.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken);
        } else if (authMode == TargetAuthMode.STATIC_HEADER && staticHeaders != null) {
            for (Map.Entry<String, String> entry : staticHeaders.entrySet()) {
                spec.header(entry.getKey(), entry.getValue());
            }
        }
        ResponseEntity<String> response = spec.retrieve().toEntity(String.class);
        if (!response.getStatusCode().is2xxSuccessful()) {
            return null;
        }
        return response.getBody();
    }

    /**
     * 对出站目标执行一次轻量的只读连通性探活（禁止重定向、不写入业务调用审计）。
     */
    public ProbeResult probeEndpoint(
        String probeUrl,
        Map<String, String> staticHeaders,
        int timeoutMs
    ) {
        long startedAt = System.nanoTime();
        RestClient client = resolveClient(Math.max(1000, Math.min(timeoutMs, 15_000)));
        String traceId = TraceIds.current();
        try {
            RestClient.RequestBodySpec spec = client
                .method(HttpMethod.GET)
                .uri(URI.create(probeUrl));
            if (traceId != null && !traceId.isBlank()) {
                spec.header("X-Trace-Id", traceId);
            }
            if (staticHeaders != null) {
                for (Map.Entry<String, String> entry : staticHeaders.entrySet()) {
                    spec.header(entry.getKey(), entry.getValue());
                }
            }
            ResponseEntity<Void> response = spec.retrieve().toBodilessEntity();
            int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            int status = response.getStatusCode().value();
            return new ProbeResult(true, status, latencyMs, "连接正常（HTTP " + status + "）");
        } catch (RestClientResponseException ex) {
            int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            int status = ex.getStatusCode().value();
            if (status >= 500) {
                return new ProbeResult(false, status, latencyMs, "目标服务返回服务端异常（HTTP " + status + "）");
            }
            String hint = (status == 401 || status == 403)
                ? "服务在线可达（HTTP " + status + "，受认证保护属正常现象）"
                : "服务端口在线可达（HTTP " + status + "，可按需配置具体探活路径）";
            return new ProbeResult(true, status, latencyMs, hint);
        } catch (RuntimeException ex) {
            int latencyMs = (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            return new ProbeResult(false, null, latencyMs, truncate("连接失败: " + ex.getMessage(), MAX_ERROR_LEN));
        }
    }

    private Long recordAudit(
        ExecutionCommand command,
        Map<String, String> effectiveStaticHeaders,
        String traceId,
        Integer httpStatus,
        boolean success,
        String bizCode,
        String errorMessage,
        int latencyMs
    ) {
        Map<String, String> maskedHeaders = new LinkedHashMap<>(command.rendered().maskedHeaders());
        for (String key : effectiveStaticHeaders.keySet()) {
            maskedHeaders.put(key, SafeTemplateRenderer.MASKED_VALUE);
        }

        Map<String, Object> maskedRequest = new LinkedHashMap<>();
        maskedRequest.put("authMode", command.authMode().name());
        maskedRequest.put("responseProtocol", command.effectiveResponseProtocol().name());
        maskedRequest.put("headers", maskedHeaders);
        maskedRequest.put("slots", command.rendered().maskedSlotValues());
        if (command.rendered().maskedBody() != null) {
            maskedRequest.put("body", command.rendered().maskedBody());
        }

        InvocationAuditEntity saved = auditRepository.insert(new InvocationAuditEntity(
            0L,
            traceId,
            command.accountId(),
            command.conversationId(),
            command.templateId(),
            command.templateCode(),
            command.targetSystemCode(),
            command.rendered().method().name(),
            command.rendered().maskedUrl(),
            objectMapper.writeValueAsString(maskedRequest),
            httpStatus,
            success,
            bizCode,
            errorMessage,
            latencyMs,
            command.llmModelUsed(),
            command.promptTokens(),
            command.completionTokens(),
            null
        ));
        return saved == null ? null : saved.id();
    }

    private ApiOutcome inspectBody(
        String rawBody,
        TargetResponseProtocol protocol,
        String successCodes
    ) {
        if (protocol == TargetResponseProtocol.HTTP_STATUS_ONLY) {
            return new ApiOutcome(true, null, null);
        }
        if (rawBody == null || rawBody.isBlank()) {
            return new ApiOutcome(true, null, null);
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            if (!root.isObject()) {
                return new ApiOutcome(true, null, null);
            }
            JsonNode codeNode = root.path("code");
            String msg = readMessageField(root);

            if (protocol == TargetResponseProtocol.CUSTOM_SUCCESS_CODE) {
                if (codeNode.isMissingNode() || codeNode.isNull()) {
                    return new ApiOutcome(true, null, msg);
                }
                String code = codeNode.isString()
                    ? codeNode.asString()
                    : codeNode.isNumber()
                        ? codeNode.numberValue().toString()
                        : codeNode.toString();
                Set<String> allowed = parseSuccessCodes(successCodes);
                boolean ok = allowed.contains(code.trim());
                return new ApiOutcome(ok, code, msg);
            }

            // BAOSYS_STANDARD（默认）
            if (codeNode.isString()) {
                String code = codeNode.asString();
                boolean ok = "SUCCESS".equals(code);
                return new ApiOutcome(ok, code, msg);
            }
            return new ApiOutcome(true, null, null);
        } catch (RuntimeException ignored) {
            return new ApiOutcome(true, null, null);
        }
    }

    private static String readMessageField(JsonNode root) {
        for (String field : new String[] {"message", "msg", "error", "errorMessage"}) {
            JsonNode node = root.path(field);
            if (node.isString() && !node.asString().isBlank()) {
                return node.asString();
            }
        }
        return null;
    }

    private static Set<String> parseSuccessCodes(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of("0", "200", "OK", "SUCCESS");
        }
        Set<String> set = new LinkedHashSet<>();
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (!trimmed.isEmpty()) {
                set.add(trimmed);
            }
        }
        return set.isEmpty() ? Set.of("0", "200", "OK", "SUCCESS") : set;
    }

    RestClient resolveClient(int timeoutMs) {
        int safeTimeout = Math.max(1000, Math.min(timeoutMs, 120_000));
        RestClient cached = clientCache.get(safeTimeout);
        if (cached != null) {
            return cached;
        }
        RestClient created = createClient(safeTimeout);
        if (clientCache.size() < MAX_CACHED_CLIENTS) {
            RestClient existing = clientCache.putIfAbsent(safeTimeout, created);
            return existing != null ? existing : created;
        }
        return created;
    }

    private RestClient createClient(int safeTimeoutMs) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(sharedHttpClient);
        factory.setReadTimeout(Duration.ofMillis(safeTimeoutMs));
        return RestClient.builder().requestFactory(factory).build();
    }

    private static HttpMethod toSpringMethod(HttpMethodType type) {
        return switch (type) {
            case GET -> HttpMethod.GET;
            case POST -> HttpMethod.POST;
            case PUT -> HttpMethod.PUT;
            case DELETE -> HttpMethod.DELETE;
            case PATCH -> HttpMethod.PATCH;
        };
    }

    private static boolean supportsBody(HttpMethodType method) {
        return method == HttpMethodType.POST
            || method == HttpMethodType.PUT
            || method == HttpMethodType.PATCH
            || method == HttpMethodType.DELETE;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text;
        }
        return text.substring(0, maxLen) + "...(truncated)";
    }

    private record ApiOutcome(boolean businessSuccess, String code, String message) {}

    /**
     * 探活测试结果。
     */
    public record ProbeResult(
        boolean reachable,
        Integer httpStatus,
        int latencyMs,
        String message
    ) {}

    public record ExecutionCommand(
        long accountId,
        Long conversationId,
        Long templateId,
        String templateCode,
        String targetSystemCode,
        TargetAuthMode authMode,
        String bearerToken,
        Map<String, String> staticHeaders,
        TargetResponseProtocol responseProtocol,
        String successCodes,
        int timeoutMs,
        String responseExtractPath,
        RenderedHttpRequest rendered,
        String llmModelUsed,
        Integer promptTokens,
        Integer completionTokens
    ) {

        /**
         * 默认 BaoSys 协议且无服务静态头的便捷构造方法。
         */
        public ExecutionCommand(
            long accountId,
            Long conversationId,
            Long templateId,
            String templateCode,
            String targetSystemCode,
            TargetAuthMode authMode,
            String bearerToken,
            int timeoutMs,
            String responseExtractPath,
            RenderedHttpRequest rendered,
            String llmModelUsed,
            Integer promptTokens,
            Integer completionTokens
        ) {
            this(
                accountId,
                conversationId,
                templateId,
                templateCode,
                targetSystemCode,
                authMode,
                bearerToken,
                Map.of(),
                TargetResponseProtocol.BAOSYS_STANDARD,
                null,
                timeoutMs,
                responseExtractPath,
                rendered,
                llmModelUsed,
                promptTokens,
                completionTokens
            );
        }

        public TargetResponseProtocol effectiveResponseProtocol() {
            return responseProtocol == null ? TargetResponseProtocol.BAOSYS_STANDARD : responseProtocol;
        }
    }

    public record TargetExecutionResult(
        Integer httpStatus,
        boolean success,
        String bizCode,
        Object extractedResponse,
        String rawResponsePreview,
        String errorMessage,
        int latencyMs,
        Long auditId
    ) {}
}
