package baosys.ai.infra.model;

import baosys.ai.app.error.AiBusinessException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 基于 Spring {@link RestClient} 的 OpenAI 兼容协议大语言模型客户端，
 * 全面支持阿里云百炼通义千问（Qwen）、DeepSeek、智谱、Ollama、vLLM 等任意兼容模型。
 */
@Component
public class OpenAiCompatibleLlmChatClient implements LlmChatClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public OpenAiCompatibleLlmChatClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public LlmChatResult complete(ResolvedModel model, LlmChatRequest request) {
        String endpoint = OpenAiCompatibleLlmAdapter.resolveChatEndpoint(model.baseUrl());
        List<Map<String, String>> wireMessages = new ArrayList<>(request.messages().size());
        for (LlmChatMessage msg : request.messages()) {
            wireMessages.add(Map.of("role", msg.role(), "content", msg.content()));
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.modelName());
        body.put("messages", wireMessages);
        body.put("temperature", request.temperature());
        body.put("max_tokens", request.maxTokens());
        if (request.jsonMode()) {
            body.put("response_format", Map.of("type", "json_object"));
        }

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
            }
            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            return parseResponse(response.getBody(), model.modelName());
        } catch (RestClientResponseException ex) {
            // 部分第三方兼容模型不支持 response_format=json_object，降级去掉该字段重试一次。
            if (request.jsonMode() && ex.getStatusCode().value() == 400) {
                body.remove("response_format");
                try {
                    RestClient.RequestBodySpec retrySpec = restClient.post()
                        .uri(endpoint)
                        .contentType(MediaType.APPLICATION_JSON);
                    if (model.apiKey() != null && !model.apiKey().isBlank()) {
                        retrySpec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
                    }
                    ResponseEntity<String> retryResp = retrySpec.body(body).retrieve().toEntity(String.class);
                    return parseResponse(retryResp.getBody(), model.modelName());
                } catch (RuntimeException retryEx) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_GATEWAY,
                        "AI_502_001",
                        "调用大语言模型失败: " + safeErrorMessage(retryEx.getMessage())
                    );
                }
            }
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_001",
                "调用大语言模型失败 (HTTP " + ex.getStatusCode().value() + "): "
                    + safeErrorMessage(ex.getResponseBodyAsString())
            );
        } catch (RuntimeException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_001",
                "调用大语言模型异常: " + safeErrorMessage(ex.getMessage())
            );
        }
    }

    private LlmChatResult parseResponse(String rawBody, String fallbackModel) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new AiBusinessException(HttpStatus.BAD_GATEWAY, "AI_502_002", "大语言模型返回空响应");
        }
        JsonNode root = objectMapper.readTree(rawBody);
        String content = root.path("choices").path(0).path("message").path("content").asString("");
        String modelUsed = root.path("model").isString() ? root.path("model").asString() : fallbackModel;
        JsonNode usage = root.path("usage");
        Integer promptTokens = usage.path("prompt_tokens").isNumber()
            ? usage.path("prompt_tokens").asInt()
            : null;
        Integer completionTokens = usage.path("completion_tokens").isNumber()
            ? usage.path("completion_tokens").asInt()
            : null;
        return new LlmChatResult(content.trim(), modelUsed, promptTokens, completionTokens);
    }

    /**
     * 剥离部分模型可能包裹在 JSON 外的 Markdown 代码块围栏。
     */
    public static String stripJsonFence(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline > 0) {
                text = text.substring(firstNewline + 1);
            }
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return text;
    }

    private static String safeErrorMessage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "未知上游错误";
        }
        String oneLine = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return oneLine.length() <= 240 ? oneLine : oneLine.substring(0, 240) + "...";
    }
}
