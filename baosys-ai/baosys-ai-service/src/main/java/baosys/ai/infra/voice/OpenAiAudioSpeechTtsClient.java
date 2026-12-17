package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ResolvedModel;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * 标准 OpenAI 兼容协议（{@code /v1/audio/speech}）语音合成客户端。
 */
@Component
public class OpenAiAudioSpeechTtsClient implements TtsProviderClient {

    private final RestClient restClient;

    public OpenAiAudioSpeechTtsClient(RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.OPENAI_AUDIO_SPEECH;
    }

    @Override
    public SynthesizedAudio synthesize(
        ResolvedModel model,
        String text,
        String voice,
        String languageType
    ) {
        String normalizedBase = model.baseUrl().endsWith("/")
            ? model.baseUrl().substring(0, model.baseUrl().length() - 1)
            : model.baseUrl();
        String endpoint = normalizedBase.endsWith("/audio/speech")
            ? normalizedBase
            : normalizedBase + "/audio/speech";

        String chosenVoice = voice != null && !voice.isBlank()
            ? voice.trim()
            : readVoice(model, "alloy");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.modelName());
        body.put("input", text);
        body.put("voice", chosenVoice);

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
            }
            ResponseEntity<byte[]> response = spec.body(body).retrieve().toEntity(byte[].class);
            byte[] bytes = response.getBody();
            if (bytes == null || bytes.length == 0) {
                throw new AiBusinessException(HttpStatus.BAD_GATEWAY, "AI_502_203", "TTS 返回空音频");
            }
            MediaType contentType = response.getHeaders().getContentType();
            String mime = contentType != null ? contentType.toString() : "audio/mpeg";
            return new SynthesizedAudio(Base64.getEncoder().encodeToString(bytes), mime, chosenVoice);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_203",
                "OpenAI TTS 合成失败 (HTTP " + ex.getStatusCode().value() + ")"
            );
        } catch (RuntimeException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_203",
                "OpenAI TTS 合成异常: " + ex.getMessage()
            );
        }
    }

    private static String readVoice(ResolvedModel model, String fallback) {
        if (model.defaultParams() == null || model.defaultParams().get("voice") == null) {
            return fallback;
        }
        String val = String.valueOf(model.defaultParams().get("voice")).trim();
        return val.isEmpty() ? fallback : val;
    }
}
