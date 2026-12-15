package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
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
 * OpenAI 兼容协议模型适配器，首批主力覆盖阿里云百炼（通义千问 Qwen LLM）、
 * DeepSeek、智谱 GLM、Ollama、vLLM 等所有兼容 {@code /chat/completions} 规范的模型。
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
        long startedAt = System.nanoTime();
        String endpoint = resolveChatEndpoint(context.baseUrl());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("messages", List.of(Map.of("role", "user", "content", "Reply with OK.")));
        body.put("max_tokens", 16);
        body.put("temperature", 0);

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
            String preview = extractReplyPreview(response.getBody());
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
        String normalized = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (normalized.endsWith("/chat/completions")) {
            return normalized;
        }
        return normalized + "/chat/completions";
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
            return "OK";
        } catch (RuntimeException ignored) {
            return "OK";
        }
    }

    private String extractApiError(String responseBody, String fallback) {
        if (responseBody != null && !responseBody.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(responseBody);
                JsonNode errMsg = root.path("error").path("message");
                if (errMsg.isString() && !errMsg.asString().isBlank()) {
                    return errMsg.asString();
                }
                JsonNode msg = root.path("message");
                if (msg.isString() && !msg.asString().isBlank()) {
                    return msg.asString();
                }
            } catch (RuntimeException ignored) {
                return responseBody;
            }
            return responseBody;
        }
        return fallback == null ? "Upstream request failed" : fallback;
    }

    private static int elapsedMs(long startedAt) {
        return (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
    }

    private static String truncatePreview(String value) {
        return value.length() <= 160 ? value : value.substring(0, 160) + "...";
    }

    private static String truncateError(String value) {
        if (value == null || value.isBlank()) {
            return "Model probe failed";
        }
        String singleLine = value.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= 300 ? singleLine : singleLine.substring(0, 300) + "...";
    }
}
