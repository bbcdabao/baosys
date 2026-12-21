package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.responses.ModelTestResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * OpenAI 兼容协议模型适配器，支持 LLM（{@code /chat/completions}）、
 * EMBEDDING（{@code /embeddings}）与 RERANK（{@code /rerank}）三类模型的连通性探测。
 */
@Component
public class OpenAiCompatibleLlmAdapter implements ModelProbeAdapter {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleLlmAdapter(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.OPENAI_COMPATIBLE;
    }

    @Override
    public ModelTestResponse probe(ModelProbeContext context) {
        if (context.modelType() == ModelType.EMBEDDING) {
            return probeEmbedding(context);
        }
        if (context.modelType() == ModelType.RERANK) {
            return probeRerank(context);
        }
        return probeChat(context);
    }

    private ModelTestResponse probeChat(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = resolveChatEndpoint(context.baseUrl());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK.")));
        body.put("max_tokens", 16);
        body.put("temperature", 0);

        return executeProbe(context, endpoint, body, startedAt, this::extractReplyPreview);
    }

    private ModelTestResponse probeEmbedding(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = resolvePathEndpoint(context.baseUrl(), "/embeddings");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("input", "BaoSys embedding connectivity check");

        return executeProbe(context, endpoint, body, startedAt, this::extractEmbeddingPreview);
    }

    private ModelTestResponse probeRerank(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = resolvePathEndpoint(context.baseUrl(), "/rerank");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("query", "BaoSys 权限隔离");
        body.put("documents", List.of("BaoSys 支持两级权限隔离", "今天天气晴朗"));
        body.put("top_n", 1);

        return executeProbe(context, endpoint, body, startedAt, this::extractRerankPreview);
    }

    private ModelTestResponse executeProbe(
        ModelProbeContext context,
        String endpoint,
        Map<String, Object> body,
        long startedAt,
        java.util.function.Function<String, String> previewExtractor
    ) {
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (context.apiKey() != null && !context.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.apiKey());
            }
            applyCustomHeaders(spec, context.defaultParams());

            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            int latencyMs = elapsedMs(startedAt);
            String preview = previewExtractor.apply(response.getBody());
            return new ModelTestResponse(
                true,
                latencyMs,
                response.getStatusCode().value(),
                preview,
                null
            );
        } catch (RestClientResponseException ex) {
            return new ModelTestResponse(
                false,
                elapsedMs(startedAt),
                ex.getStatusCode().value(),
                null,
                truncateError(extractApiError(ex.getResponseBodyAsString(), ex.getMessage()))
            );
        } catch (RuntimeException ex) {
            return new ModelTestResponse(
                false,
                elapsedMs(startedAt),
                null,
                null,
                truncateError(ex.getMessage())
            );
        }
    }

    static String resolveChatEndpoint(String baseUrl) {
        return resolvePathEndpoint(baseUrl, "/chat/completions");
    }

    static String resolvePathEndpoint(String baseUrl, String suffix) {
        String normalized = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (normalized.endsWith(suffix)) {
            return normalized;
        }
        return normalized + suffix;
    }

    private void applyCustomHeaders(RestClient.RequestBodySpec spec, Map<String, Object> defaultParams) {
        if (defaultParams == null) {
            return;
        }
        Object headersObj = defaultParams.get("extraHeaders");
        if (!(headersObj instanceof Map<?, ?> headersMap)) {
            return;
        }
        for (Map.Entry<?, ?> entry : headersMap.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String headerName = String.valueOf(entry.getKey()).trim();
            if (!headerName.isEmpty() && !HttpHeaders.AUTHORIZATION.equalsIgnoreCase(headerName)) {
                spec.header(headerName, String.valueOf(entry.getValue()));
            }
        }
    }

    private String extractReplyPreview(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "OK";
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            JsonNode content = root.path("choices").path(0).path("message").path("content");
            if (content.isString() && !content.asString().isBlank()) {
                return truncatePreview(content.asString().trim());
            }
        } catch (RuntimeException ignored) {
            // Fall through to generic preview.
        }
        return "OK";
    }

    private String extractEmbeddingPreview(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "OK (embedding)";
        }
        try {
            JsonNode vec = objectMapper.readTree(rawBody).path("data").path(0).path("embedding");
            if (vec.isArray()) {
                return "OK (dim=" + vec.size() + ")";
            }
        } catch (RuntimeException ignored) {
            // Fall through.
        }
        return "OK (embedding)";
    }

    private String extractRerankPreview(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            return "OK (rerank)";
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            JsonNode results = root.has("results") ? root.path("results") : root.path("output").path("results");
            if (results.isArray() && !results.isEmpty()) {
                double score = results.path(0).path("relevance_score").asDouble(0.0);
                return String.format("OK (top1 score=%.3f)", score);
            }
        } catch (RuntimeException ignored) {
            // Fall through.
        }
        return "OK (rerank)";
    }

    private String extractApiError(String rawBody, String fallback) {
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(rawBody);
                JsonNode errMsg = root.path("error").path("message");
                if (errMsg.isString() && !errMsg.asString().isBlank()) {
                    return errMsg.asString();
                }
                JsonNode msg = root.path("message");
                if (msg.isString() && !msg.asString().isBlank()) {
                    return msg.asString();
                }
            } catch (RuntimeException ignored) {
                return rawBody;
            }
        }
        return fallback == null ? "模型探测请求失败" : fallback;
    }

    private static int elapsedMs(long startedAt) {
        return (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
    }

    private static String truncatePreview(String value) {
        return value.length() <= 160 ? value : value.substring(0, 160) + "...";
    }

    private static String truncateError(String value) {
        if (value == null) {
            return "模型探测失败";
        }
        return value.length() <= 400 ? value : value.substring(0, 400) + "...";
    }
}
