package baosys.ai.infra.model;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.api.module.payloads.ModelType;
import baosys.ai.api.module.responses.ModelTestResponse;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class ModelProbeAdaptersTest {

    private HttpServer server;
    private String baseUrl;
    private ModelProbeRouter router;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/compatible-mode/v1/chat/completions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            if (!"Bearer sk-valid".equals(auth)) {
                byte[] err = "{\"error\":{\"message\":\"Invalid API key\"}}"
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(401, err.length);
                exchange.getResponseBody().write(err);
                exchange.close();
                return;
            }
            byte[] ok = "{\"choices\":[{\"message\":{\"content\":\"OK\"}}]}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/compatible-mode/v1/embeddings", exchange -> {
            byte[] ok = "{\"data\":[{\"index\":0,\"embedding\":[0.1,0.2,0.3]}]}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/compatible-mode/v1/rerank", exchange -> {
            byte[] ok = "{\"results\":[{\"index\":0,\"relevance_score\":0.952}]}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.createContext("/api/v1/services/aigc/multimodal-generation/generation", exchange -> {
            byte[] ok = "{\"output\":{\"audio\":{\"url\":\"https://oss.example/test.wav\"}}}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        var mapper = JsonMapper.builder().build();
        var restClient = RestClient.builder().build();
        router = new ModelProbeRouter(List.of(
            new OpenAiCompatibleLlmAdapter(restClient, mapper),
            new VoiceModelProbeAdapter(restClient, mapper)
        ));
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void probesQwenLlmSuccessAndAuthFailure() {
        ModelTestResponse ok = router.probe(new ModelProbeContext(
            ModelType.LLM,
            ModelProtocol.OPENAI_COMPATIBLE,
            baseUrl + "/compatible-mode/v1",
            "qwen-plus",
            "sk-valid",
            Map.of(),
            Map.of()
        ));
        assertThat(ok.success()).isTrue();
        assertThat(ok.httpStatus()).isEqualTo(200);
        assertThat(ok.replyPreview()).isEqualTo("OK");

        ModelTestResponse fail = router.probe(new ModelProbeContext(
            ModelType.LLM,
            ModelProtocol.OPENAI_COMPATIBLE,
            baseUrl + "/compatible-mode/v1",
            "qwen-plus",
            "sk-bad",
            Map.of(),
            Map.of()
        ));
        assertThat(fail.success()).isFalse();
        assertThat(fail.httpStatus()).isEqualTo(401);
        assertThat(fail.errorMessage()).contains("Invalid API key");
    }

    @Test
    void probesEmbeddingAndRerankModels() {
        ModelTestResponse emb = router.probe(new ModelProbeContext(
            ModelType.EMBEDDING,
            ModelProtocol.OPENAI_COMPATIBLE,
            baseUrl + "/compatible-mode/v1",
            "text-embedding-v3",
            "sk-valid",
            Map.of(),
            Map.of()
        ));
        assertThat(emb.success()).isTrue();
        assertThat(emb.replyPreview()).contains("dim=3");

        ModelTestResponse rerank = router.probe(new ModelProbeContext(
            ModelType.RERANK,
            ModelProtocol.OPENAI_COMPATIBLE,
            baseUrl + "/compatible-mode/v1",
            "gte-rerank-v2",
            "sk-valid",
            Map.of(),
            Map.of()
        ));
        assertThat(rerank.success()).isTrue();
        assertThat(rerank.replyPreview()).contains("0.952");
    }

    @Test
    void probesDashScopeTtsAsrAndBrowserFallback() {
        ModelTestResponse tts = router.probe(new ModelProbeContext(
            ModelType.TTS,
            ModelProtocol.DASHSCOPE_QWEN_TTS,
            baseUrl,
            "qwen3-tts-flash",
            "sk-valid",
            Map.of(),
            Map.of("voice", "Cherry")
        ));
        assertThat(tts.success()).isTrue();
        assertThat(tts.replyPreview()).contains("Cherry");

        ModelTestResponse asr = router.probe(new ModelProbeContext(
            ModelType.ASR,
            ModelProtocol.DASHSCOPE_CHAT_AUDIO,
            baseUrl + "/compatible-mode/v1",
            "qwen3-asr-flash",
            "sk-valid",
            Map.of(),
            Map.of()
        ));
        assertThat(asr.success()).isTrue();

        ModelTestResponse browser = router.probe(new ModelProbeContext(
            ModelType.TTS,
            ModelProtocol.BROWSER_WEB_SPEECH,
            "browser://web-speech",
            "web-speech",
            null,
            Map.of(),
            Map.of()
        ));
        assertThat(browser.success()).isTrue();
    }
}
