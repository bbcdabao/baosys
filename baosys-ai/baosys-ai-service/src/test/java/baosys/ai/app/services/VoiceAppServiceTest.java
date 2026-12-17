package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.payloads.TtsSynthesizeRequest;
import baosys.ai.api.module.responses.AsrTranscribeResponse;
import baosys.ai.api.module.responses.TtsSynthesizeResponse;
import baosys.ai.api.module.responses.VoiceCapabilitiesResponse;
import baosys.ai.infra.crypto.AesGcmCryptoService;
import baosys.ai.infra.crypto.AiCryptoProperties;
import baosys.ai.infra.model.ModelRoutingService;
import baosys.ai.infra.persistence.ModelProviderEntity;
import baosys.ai.infra.persistence.ModelProviderRepository;
import baosys.ai.infra.voice.DashScopeChatAudioAsrClient;
import baosys.ai.infra.voice.DashScopeQwenTtsClient;
import baosys.ai.infra.voice.OpenAiAudioSpeechTtsClient;
import baosys.ai.infra.voice.OpenAiWhisperAsrClient;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class VoiceAppServiceTest {

    private HttpServer server;
    private String baseUrl;
    private VoiceAppService voiceService;
    private List<ModelProviderEntity> activeAsrModels;
    private List<ModelProviderEntity> activeTtsModels;

    @BeforeEach
    void setUp() throws IOException {
        activeAsrModels = new ArrayList<>();
        activeTtsModels = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compatible-mode/v1/chat/completions", exchange -> {
            byte[] ok = "{\"choices\":[{\"message\":{\"content\":\"帮我创建一个账户\"}}]}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/api/v1/services/aigc/multimodal-generation/generation", exchange -> {
            String audioUrl = baseUrl + "/oss/hello.wav";
            byte[] ok = ("{\"output\":{\"audio\":{\"url\":\"" + audioUrl + "\"}}}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/oss/hello.wav", exchange -> {
            byte[] wav = "RIFFFAKEWAVDATA".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "audio/wav");
            exchange.sendResponseHeaders(200, wav.length);
            exchange.getResponseBody().write(wav);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        JsonMapper mapper = JsonMapper.builder().build();
        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        AesGcmCryptoService crypto = new AesGcmCryptoService(cryptoProps);

        ModelProviderRepository repo = new ModelProviderRepository(null) {
            @Override
            public List<ModelProviderEntity> findActiveByTypeOrdered(ModelType modelType) {
                return switch (modelType) {
                    case ASR -> activeAsrModels;
                    case TTS -> activeTtsModels;
                    default -> List.of();
                };
            }
        };
        ModelRoutingService routing = new ModelRoutingService(repo, crypto, mapper);
        RestClient restClient = RestClient.builder().build();

        voiceService = new VoiceAppService(
            routing,
            List.of(
                new DashScopeChatAudioAsrClient(restClient, mapper),
                new OpenAiWhisperAsrClient(restClient, mapper)
            ),
            List.of(
                new DashScopeQwenTtsClient(restClient, mapper),
                new OpenAiAudioSpeechTtsClient(restClient)
            )
        );
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void fallsBackToBrowserWhenNoCloudVoiceConfigured() {
        VoiceCapabilitiesResponse caps = voiceService.capabilities();
        assertThat(caps.asrMode()).isEqualTo("BROWSER");
        assertThat(caps.ttsMode()).isEqualTo("BROWSER");

        TtsSynthesizeResponse tts = voiceService.synthesize(
            new TtsSynthesizeRequest("账户已创建成功！", null, null, null)
        );
        assertThat(tts.useBrowserFallback()).isTrue();
        assertThat(tts.spokenText()).isEqualTo("账户已创建成功！");
        assertThat(tts.audioBase64()).isNull();
    }

    @Test
    void runsDashScopeAsrTtsAndSentenceStreamingWithUrlProxy() {
        AiCryptoProperties cryptoProps = new AiCryptoProperties();
        cryptoProps.setMasterKey(Base64.getEncoder().encodeToString(new byte[32]));
        String encrypted = new AesGcmCryptoService(cryptoProps).encrypt("sk-dashscope-test");

        activeAsrModels.add(new ModelProviderEntity(
            1L, "qwen3-asr", "Qwen3 ASR", ModelType.ASR, ModelProtocol.DASHSCOPE_CHAT_AUDIO,
            baseUrl + "/compatible-mode/v1", "qwen3-asr-flash", encrypted, "sk-d****test",
            "{}", "{}", true, 10, true, 101L, OffsetDateTime.now(), OffsetDateTime.now()
        ));
        activeTtsModels.add(new ModelProviderEntity(
            2L, "qwen3-tts", "Qwen3 TTS", ModelType.TTS, ModelProtocol.DASHSCOPE_QWEN_TTS,
            baseUrl, "qwen3-tts-flash", encrypted, "sk-d****test",
            "{}", "{\"voice\":\"Cherry\"}", true, 10, true, 101L,
            OffsetDateTime.now(), OffsetDateTime.now()
        ));

        VoiceCapabilitiesResponse caps = voiceService.capabilities();
        assertThat(caps.asrMode()).isEqualTo("SERVER");
        assertThat(caps.ttsMode()).isEqualTo("SERVER");
        assertThat(caps.defaultVoice()).isEqualTo("Cherry");

        AsrTranscribeResponse asr = voiceService.transcribe(
            "RIFFAUDIO".getBytes(StandardCharsets.UTF_8),
            "wav",
            "speech.wav",
            null
        );
        assertThat(asr.text()).isEqualTo("帮我创建一个账户");
        assertThat(asr.modelUsed()).isEqualTo("qwen3-asr-flash");

        TtsSynthesizeResponse tts = voiceService.synthesize(
            new TtsSynthesizeRequest("你好，欢迎使用。", null, null, null)
        );
        assertThat(tts.useBrowserFallback()).isFalse();
        assertThat(tts.voiceUsed()).isEqualTo("Cherry");
        assertThat(tts.mimeType()).contains("audio/wav");
        assertThat(new String(Base64.getDecoder().decode(tts.audioBase64()), StandardCharsets.UTF_8))
            .isEqualTo("RIFFFAKEWAVDATA");

        List<VoiceAppService.StreamAudioChunk> chunks = new ArrayList<>();
        voiceService.synthesizeStream(
            new TtsSynthesizeRequest("第一句完成。第二句完成！", null, null, null),
            chunks::add
        );
        assertThat(chunks).hasSize(2);
        assertThat(chunks.get(0).index()).isEqualTo(0);
        assertThat(chunks.get(1).index()).isEqualTo(1);

        assertThatThrownBy(() -> voiceService.transcribe(new byte[] {1, 2}, "exe", "bad.exe", null))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_400_403");
    }
}
