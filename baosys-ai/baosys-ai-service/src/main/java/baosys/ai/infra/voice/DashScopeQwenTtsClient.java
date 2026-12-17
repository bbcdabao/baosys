package baosys.ai.infra.voice;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.model.ResolvedModel;
import java.net.URI;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 阿里云百炼 {@code qwen3-tts-flash} 原生多模态生成 HTTP 语音合成客户端。
 *
 * <p>若百炼响应返回临时音频 URL，由服务端安全代理拉取字节并转为 Base64 回传前端，
 * 避免前端跨域 CORS 限制及外部签名链接暴露。</p>
 */
@Component
public class DashScopeQwenTtsClient implements TtsProviderClient {

    private static final String GENERATION_PATH =
        "/api/v1/services/aigc/multimodal-generation/generation";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public DashScopeQwenTtsClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.DASHSCOPE_QWEN_TTS;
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
        String endpoint = normalizedBase.endsWith("/generation")
            ? normalizedBase
            : normalizedBase + GENERATION_PATH;

        String chosenVoice = firstNonBlank(voice, readParam(model, "voice"), "Cherry");
        String chosenLang = firstNonBlank(languageType, readParam(model, "languageType"), "Chinese");

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", text);
        input.put("voice", chosenVoice);
        input.put("language_type", chosenLang);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model.modelName());
        body.put("input", input);

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (model.apiKey() != null && !model.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + model.apiKey());
            }
            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            JsonNode root = objectMapper.readTree(response.getBody());
            JsonNode audioNode = root.path("output").path("audio");
            String inlineData = audioNode.path("data").asString("").trim();
            if (!inlineData.isEmpty()) {
                return new SynthesizedAudio(inlineData, "audio/wav", chosenVoice);
            }
            String audioUrl = audioNode.path("url").asString("").trim();
            if (!audioUrl.isEmpty()) {
                ResponseEntity<byte[]> audioResp = restClient.get()
                    .uri(URI.create(audioUrl))
                    .retrieve()
                    .toEntity(byte[].class);
                byte[] bytes = audioResp.getBody();
                if (bytes == null || bytes.length == 0) {
                    throw new AiBusinessException(
                        HttpStatus.BAD_GATEWAY,
                        "AI_502_202",
                        "百炼 TTS 返回的音频文件为空"
                    );
                }
                MediaType contentType = audioResp.getHeaders().getContentType();
                String mime = contentType != null ? contentType.toString() : "audio/wav";
                return new SynthesizedAudio(
                    Base64.getEncoder().encodeToString(bytes),
                    mime,
                    chosenVoice
                );
            }
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_202",
                "百炼 TTS 响应未包含音频数据或下载地址"
            );
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_201",
                "百炼语音合成失败 (HTTP " + ex.getStatusCode().value() + "): "
                    + truncate(ex.getResponseBodyAsString())
            );
        } catch (RuntimeException ex) {
            throw new AiBusinessException(
                HttpStatus.BAD_GATEWAY,
                "AI_502_201",
                "百炼语音合成异常: " + truncate(ex.getMessage())
            );
        }
    }

    private static String readParam(ResolvedModel model, String key) {
        if (model.defaultParams() == null) {
            return null;
        }
        Object val = model.defaultParams().get(key);
        return val == null ? null : String.valueOf(val).trim();
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null && !c.isBlank()) {
                return c.trim();
            }
        }
        return "";
    }

    private static String truncate(String val) {
        if (val == null || val.isBlank()) {
            return "未知错误";
        }
        String clean = val.replace('\r', ' ').replace('\n', ' ').trim();
        return clean.length() <= 240 ? clean : clean.substring(0, 240) + "...";
    }
}
