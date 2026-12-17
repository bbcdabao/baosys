package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ResolvedModel;
import java.util.Base64;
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
 * 阿里云百炼 {@code qwen3-asr-flash}（OpenAI 兼容 Chat Completions + {@code input_audio}）识别客户端。
 */
@Component
public class DashScopeChatAudioAsrClient implements AsrProviderClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public DashScopeChatAudioAsrClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.DASHSCOPE_CHAT_AUDIO;
    }

    @Override
    public String transcribe(ResolvedModel model, byte[] audioBytes, String audioFormat, String filename) {
        String normalizedBase = model.baseUrl().endsWith("/")
            ? model.baseUrl().substring(0, model.baseUrl().length() - 1)
            : model.baseUrl();
        String endpoint = normalizedBase.endsWith("/chat/completions")
            ? normalizedBase
            : normalizedBase + "/chat/completions";

        String fmt = audioFormat == null || audioFormat.isBlank() ? "wav" : audioFormat.toLowerCase();
        String dataUri = "data:audio/" + fmt + ";base64," + Base64.getEncoder().encodeToString(audioBytes);

        Map<String, Object> audioPart = Map.of(
            "type", "input_audio",
            "input_audio", Map.of("data", dataUri, "format", fmt)
        );
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.modelName());
        body.put("messages", List.of(Map.of("role", "user", "content", List.of(audioPart))));

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
            }
            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            JsonNode root = objectMapper.readTree(response.getBody());
            return root.path("choices").path(0).path("message").path("content").asString("").trim();
        } catch (RestClientResponseException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_101",
                "语音识别调用失败 (HTTP " + ex.getStatusCode().value() + "): "
                    + truncate(ex.getResponseBodyAsString())
            );
        } catch (RuntimeException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_101",
                "语音识别调用异常: " + truncate(ex.getMessage())
            );
        }
    }

    private static String truncate(String val) {
        if (val == null || val.isBlank()) {
            return "未知错误";
        }
        String clean = val.replace('\r', ' ').replace('\n', ' ').trim();
        return clean.length() <= 240 ? clean : clean.substring(0, 240) + "...";
    }
}
