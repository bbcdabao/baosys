package baosys.ai.infra.template;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.infra.persistence.InvocationAuditEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.common.web.TraceIds;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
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
 * 下游业务子系统 HTTP 模板执行器：严格使用白名单基址，默认透传当前登录用户的 Bearer JWT，
 * 并自动记录脱敏审计日志。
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

        try {
            RestClient.RequestBodySpec spec = client
                .method(toSpringMethod(command.rendered().method()))
                .uri(URI.create(command.rendered().resolvedUrl()));

            if (traceId != null && !traceId.isBlank()) {
                spec.header("X-Trace-Id", traceId);
            }
            for (Map.Entry<String, String> header : command.rendered().headers().entrySet()) {
                spec.header(header.getKey(), header.getValue());
            }
            if (command.authMode() == TargetAuthMode.USER_JWT_PASSTHROUGH
                && command.bearerToken() != null
                && !command.bearerToken().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + command.bearerToken());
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
            ApiOutcome outcome = inspectBody(rawBody);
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
            ApiOutcome outcome = inspectBody(rawBody);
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
        Long auditId = recordAudit(command, traceId, httpStatus, success, bizCode, errorMessage, latencyMs);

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
        }
        ResponseEntity<String> response = spec.retrieve().toEntity(String.class);
        if (!response.getStatusCode().is2xxSuccessful()) {
            return null;
        }
        return response.getBody();
    }

    private Long recordAudit(
        ExecutionCommand command,
        String traceId,
        Integer httpStatus,
        boolean success,
        String bizCode,
        String errorMessage,
        int latencyMs
    ) {
        Map<String, Object> maskedRequest = new LinkedHashMap<>();
        maskedRequest.put("authMode", command.authMode().name());
        maskedRequest.put("headers", command.rendered().maskedHeaders());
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

    private ApiOutcome inspectBody(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return new ApiOutcome(true, null, null);
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            JsonNode codeNode = root.path("code");
            if (codeNode.isString()) {
                String code = codeNode.asString();
                String msg = root.path("message").isString() ? root.path("message").asString() : null;
                boolean ok = "SUCCESS".equals(code);
                return new ApiOutcome(ok, code, msg);
            }
            return new ApiOutcome(true, null, null);
        } catch (RuntimeException ignored) {
            return new ApiOutcome(true, null, null);
        }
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

    private static String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLen ? value : value.substring(0, maxLen) + "...";
    }

    private record ApiOutcome(boolean businessSuccess, String code, String message) {}

    /**
     * 执行命令载荷。
     */
    public record ExecutionCommand(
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
    ) {}

    /**
     * 执行结果。
     */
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
