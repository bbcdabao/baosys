package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ResolvedModel;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 标准 OpenAI Whisper 兼容协议（{@code /v1/audio/transcriptions}）语音识别客户端。
 */
@Component
public class OpenAiWhisperAsrClient implements AsrProviderClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public OpenAiWhisperAsrClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.OPENAI_WHISPER;
    }

    @Override
    public String transcribe(ResolvedModel model, byte[] audioBytes, String audioFormat, String filename) {
        String normalizedBase = model.baseUrl().endsWith("/")
            ? model.baseUrl().substring(0, model.baseUrl().length() - 1)
            : model.baseUrl();
        String endpoint = normalizedBase.endsWith("/audio/transcriptions")
            ? normalizedBase
            : normalizedBase + "/audio/transcriptions";

        String safeName = filename != null && !filename.isBlank()
            ? filename
            : "speech." + (audioFormat == null ? "wav" : audioFormat);
        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        multipart.add("model", model.modelName());
        multipart.add("file", new ByteArrayResource(audioBytes) {
            @Override
            public String getFilename() {
                return safeName;
            }
        });

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.MULTIPART_FORM_DATA);
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
            }
            ResponseEntity<String> response = spec.body(multipart).retrieve().toEntity(String.class);
            JsonNode root = objectMapper.readTree(response.getBody());
            return root.path("text").asString("").trim();
        } catch (RestClientResponseException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_102",
                "Whisper 识别失败 (HTTP " + ex.getStatusCode().value() + "): "
                    + truncate(ex.getResponseBodyAsString())
            );
        } catch (RuntimeException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_102",
                "Whisper 识别异常: " + truncate(ex.getMessage())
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
