package baosys.ai.infra.model;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.responses.ModelTestResponse;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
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
 * 语音模型（ASR / TTS）连通性探针适配器，覆盖阿里云百炼 {@code qwen3-asr-flash}、
 * {@code qwen3-tts-flash}、OpenAI 兼容语音端点与浏览器原生语音兜底。
 */
@Component
public class VoiceModelProbeAdapter implements ModelProbeAdapter {

    private static final String DASHSCOPE_TTS_PATH =
        "/api/v1/services/aigc/multimodal-generation/generation";
    private static final byte[] SILENT_WAV_BYTES = buildSilentWavBytes();

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public VoiceModelProbeAdapter(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = restClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean supports(ModelProtocol protocol) {
        return protocol == ModelProtocol.DASHSCOPE_CHAT_AUDIO
            || protocol == ModelProtocol.DASHSCOPE_QWEN_TTS
            || protocol == ModelProtocol.OPENAI_WHISPER
            || protocol == ModelProtocol.OPENAI_AUDIO_SPEECH
            || protocol == ModelProtocol.BROWSER_WEB_SPEECH;
    }

    @Override
    public ModelTestResponse probe(ModelProbeContext context) {
        return switch (context.protocol()) {
            case BROWSER_WEB_SPEECH -> new ModelTestResponse(
                true,
                0,
                200,
                "浏览器原生 Web Speech API 无需远端凭据，前端可直接使用",
                null
            );
            case DASHSCOPE_QWEN_TTS -> probeDashScopeTts(context);
            case DASHSCOPE_CHAT_AUDIO -> probeDashScopeChatAudio(context);
            case OPENAI_AUDIO_SPEECH -> probeOpenAiAudioSpeech(context);
            case OPENAI_WHISPER -> probeOpenAiWhisper(context);
            default -> new ModelTestResponse(false, 0, null, null, "Unsupported protocol");
        };
    }

    private ModelTestResponse probeDashScopeTts(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = resolveDashScopeTtsEndpoint(context.baseUrl());
        String voice = readStringParam(context.defaultParams(), "voice", "Cherry");
        String languageType = readStringParam(context.defaultParams(), "languageType", "Chinese");

        Map<String, Object> input = new LinkedHashMap<>();
        input.put("text", "你好");
        input.put("voice", voice);
        input.put("language_type", languageType);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("input", input);

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (context.apiKey() != null && !context.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.apiKey());
            }
            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            int latencyMs = elapsedMs(startedAt);
            String preview = parseDashScopeTtsPreview(response.getBody(), voice);
            return new ModelTestResponse(true, latencyMs, response.getStatusCode().value(), preview, null);
        } catch (RestClientResponseException ex) {
            return failureFromHttp(startedAt, ex);
        } catch (RuntimeException ex) {
            return new ModelTestResponse(false, elapsedMs(startedAt), null, null, truncate(ex.getMessage()));
        }
    }

    private ModelTestResponse probeDashScopeChatAudio(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = OpenAiCompatibleLlmAdapter.resolveChatEndpoint(context.baseUrl());
        String base64Audio = Base64.getEncoder().encodeToString(SILENT_WAV_BYTES);

        Map<String, Object> audioPart = Map.of(
            "type", "input_audio",
            "input_audio", Map.of("data", "data:audio/wav;base64," + base64Audio, "format", "wav")
        );
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", context.modelName());
        body.put("messages", List.of(Map.of("role", "user", "content", List.of(audioPart))));

        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (context.apiKey() != null && !context.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.apiKey());
            }
            ResponseEntity<String> response = spec.body(body).retrieve().toEntity(String.class);
            return new ModelTestResponse(
                true,
                elapsedMs(startedAt),
                response.getStatusCode().value(),
                "ASR 语音识别端点连通正常（" + context.modelName() + "）",
                null
            );
        } catch (RestClientResponseException ex) {
            return failureFromHttp(startedAt, ex);
        } catch (RuntimeException ex) {
            return new ModelTestResponse(false, elapsedMs(startedAt), null, null, truncate(ex.getMessage()));
        }
    }

    private ModelTestResponse probeOpenAiAudioSpeech(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = context.baseUrl().endsWith("/audio/speech")
            ? context.baseUrl()
            : context.baseUrl() + "/audio/speech";
        String voice = readStringParam(context.defaultParams(), "voice", "alloy");
        Map<String, Object> body = Map.of(
            "model", context.modelName(),
            "input", "OK",
            "voice", voice
        );
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON);
            if (context.apiKey() != null && !context.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.apiKey());
            }
            ResponseEntity<byte[]> response = spec.body(body).retrieve().toEntity(byte[].class);
            int size = response.getBody() == null ? 0 : response.getBody().length;
            return new ModelTestResponse(
                true,
                elapsedMs(startedAt),
                response.getStatusCode().value(),
                "TTS 合成正常，返回音频 " + size + " bytes",
                null
            );
        } catch (RestClientResponseException ex) {
            return failureFromHttp(startedAt, ex);
        } catch (RuntimeException ex) {
            return new ModelTestResponse(false, elapsedMs(startedAt), null, null, truncate(ex.getMessage()));
        }
    }

    private ModelTestResponse probeOpenAiWhisper(ModelProbeContext context) {
        long startedAt = System.nanoTime();
        String endpoint = context.baseUrl().endsWith("/audio/transcriptions")
            ? context.baseUrl()
            : context.baseUrl() + "/audio/transcriptions";
        MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
        multipart.add("model", context.modelName());
        multipart.add("file", new ByteArrayResource(SILENT_WAV_BYTES) {
            @Override
            public String getFilename() {
                return "probe.wav";
            }
        });
        try {
            RestClient.RequestBodySpec spec = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.MULTIPART_FORM_DATA);
            if (context.apiKey() != null && !context.apiKey().isBlank()) {
                spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + context.apiKey());
            }
            ResponseEntity<String> response = spec.body(multipart).retrieve().toEntity(String.class);
            return new ModelTestResponse(
                true,
                elapsedMs(startedAt),
                response.getStatusCode().value(),
                "Whisper ASR 端点连通正常",
                null
            );
        } catch (RestClientResponseException ex) {
            return failureFromHttp(startedAt, ex);
        } catch (RuntimeException ex) {
            return new ModelTestResponse(false, elapsedMs(startedAt), null, null, truncate(ex.getMessage()));
        }
    }

    static String resolveDashScopeTtsEndpoint(String baseUrl) {
        String normalized = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        if (normalized.endsWith("/generation")) {
            return normalized;
        }
        return normalized + DASHSCOPE_TTS_PATH;
    }

    private String parseDashScopeTtsPreview(String rawBody, String voice) {
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(rawBody);
                JsonNode audio = root.path("output").path("audio");
                if (!audio.isMissingNode() && !audio.isNull()) {
                    return "DashScope TTS 合成正常（音色: " + voice + "）";
                }
            } catch (RuntimeException ignored) {
                // Fall through to generic success preview.
            }
        }
        return "DashScope TTS 端点连通正常（音色: " + voice + "）";
    }

    private ModelTestResponse failureFromHttp(long startedAt, RestClientResponseException ex) {
        String error = ex.getResponseBodyAsString();
        if (error != null && !error.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(error);
                JsonNode msg = root.path("message");
                if (msg.isString() && !msg.asString().isBlank()) {
                    error = msg.asString();
                } else {
                    JsonNode errMsg = root.path("error").path("message");
                    if (errMsg.isString() && !errMsg.asString().isBlank()) {
                        error = errMsg.asString();
                    }
                }
            } catch (RuntimeException ignored) {
                // Keep raw response body as error preview.
            }
        } else {
            error = ex.getMessage();
        }
        return new ModelTestResponse(
            false,
            elapsedMs(startedAt),
            ex.getStatusCode().value(),
            null,
            truncate(error)
        );
    }

    private static String readStringParam(Map<String, Object> params, String key, String defaultValue) {
        if (params == null) {
            return defaultValue;
        }
        Object val = params.get(key);
        if (val == null) {
            return defaultValue;
        }
        String str = String.valueOf(val).trim();
        return str.isEmpty() ? defaultValue : str;
    }

    private static int elapsedMs(long startedAt) {
        return (int) Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
    }

    private static String truncate(String value) {
        if (value == null || value.isBlank()) {
            return "Model probe failed";
        }
        String singleLine = value.replace('\r', ' ').replace('\n', ' ').trim();
        return singleLine.length() <= 300 ? singleLine : singleLine.substring(0, 300) + "...";
    }

    /**
     * 构造 200ms 16kHz 16-bit 单声道静音 WAV，用于 ASR 连通性探针。
     */
    private static byte[] buildSilentWavBytes() {
        int sampleRate = 16_000;
        int numChannels = 1;
        int bitsPerSample = 16;
        int numSamples = sampleRate / 5;
        int dataSize = numSamples * numChannels * (bitsPerSample / 8);
        int chunkSize = 36 + dataSize;

        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.put(new byte[] {'R', 'I', 'F', 'F'});
        header.putInt(chunkSize);
        header.put(new byte[] {'W', 'A', 'V', 'E'});
        header.put(new byte[] {'f', 'm', 't', ' '});
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) numChannels);
        header.putInt(sampleRate);
        header.putInt(sampleRate * numChannels * (bitsPerSample / 8));
        header.putShort((short) (numChannels * (bitsPerSample / 8)));
        header.putShort((short) bitsPerSample);
        header.put(new byte[] {'d', 'a', 't', 'a'});
        header.putInt(dataSize);

        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataSize);
        out.writeBytes(header.array());
        out.writeBytes(new byte[dataSize]);
        return out.toByteArray();
    }
}
