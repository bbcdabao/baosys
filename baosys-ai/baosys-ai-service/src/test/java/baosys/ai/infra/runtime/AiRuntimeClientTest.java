package baosys.ai.infra.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.app.error.AiBusinessException;
import baosys.common.web.TraceIds;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import tools.jackson.databind.json.JsonMapper;

class AiRuntimeClientTest {

    private HttpServer mockRuntimeServer;
    private AiRuntimeClient client;
    private AtomicReference<String> capturedToken;
    private AtomicReference<String> capturedTraceId;
    private AtomicReference<String> deletedThreadPath;

    @BeforeEach
    void setUp() throws IOException {
        capturedToken = new AtomicReference<>();
        capturedTraceId = new AtomicReference<>();
        deletedThreadPath = new AtomicReference<>();

        mockRuntimeServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockRuntimeServer.createContext("/runtime/v1/chat/stream", exchange -> {
            capturedToken.set(exchange.getRequestHeaders().getFirst(AiRuntimeClient.HEADER_INTERNAL_TOKEN));
            capturedTraceId.set(exchange.getRequestHeaders().getFirst(AiRuntimeClient.HEADER_TRACE_ID));
            String sse = ""
                + "event: status\n"
                + "data: {\"stage\":\"routing\"}\n\n"
                + "event: node_event\n"
                + "data: {\"nodeId\":\"intent_router\",\"label\":\"意图路由分析\",\"state\":\"done\"}\n\n"
                + "event: delta\n"
                + "data: {\"text\":\"你好，\"}\n\n"
                + "event: delta\n"
                + "data: {\"text\":\"世界\"}\n\n"
                + "event: done\n"
                + "data: {\"sessionUuid\":\"s-1\",\"threadId\":\"s-1\",\"replyText\":\"你好，世界\","
                + "\"route\":\"direct_chat\",\"llmModelUsed\":\"qwen-plus\",\"nodeTraces\":[]}\n\n";
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        mockRuntimeServer.createContext("/runtime/v1/chat/turn", exchange -> {
            capturedToken.set(exchange.getRequestHeaders().getFirst(AiRuntimeClient.HEADER_INTERNAL_TOKEN));
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("trigger-500")) {
                byte[] err = "{\"detail\":\"upstream error\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(502, err.length);
                exchange.getResponseBody().write(err);
                exchange.close();
                return;
            }
            byte[] ok = ("{\"sessionUuid\":\"s-2\",\"threadId\":\"s-2\",\"replyText\":\"同步回复\","
                + "\"route\":\"direct_chat\",\"llmModelUsed\":\"qwen-plus\",\"nodeTraces\":[]}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        mockRuntimeServer.createContext("/runtime/v1/threads/", exchange -> {
            deletedThreadPath.set(exchange.getRequestURI().getPath());
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        mockRuntimeServer.createContext("/runtime/v1/chat/resume", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (body.contains("missing-thread")) {
                byte[] conflict = "{\"detail\":\"not interrupted\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(409, conflict.length);
                exchange.getResponseBody().write(conflict);
                exchange.close();
                return;
            }
            byte[] ok = ("{\"sessionUuid\":\"s-3\",\"threadId\":\"s-3\",\"replyText\":\"已恢复执行\","
                + "\"route\":\"subgraph_dispatch\",\"llmModelUsed\":\"qwen-plus\",\"nodeTraces\":[],"
                + "\"interrupted\":false,\"executed\":true,\"executionSuccess\":true,\"auditId\":42}")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        mockRuntimeServer.start();

        AiRuntimeProperties props = new AiRuntimeProperties();
        props.setEnabled(true);
        props.setBaseUrl("http://127.0.0.1:" + mockRuntimeServer.getAddress().getPort());
        props.setInternalToken("internal-secret-123");
        client = new AiRuntimeClient(props, JsonMapper.builder().build());
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        if (mockRuntimeServer != null) {
            mockRuntimeServer.stop(0);
        }
    }

    @Test
    void streamsSseFramesAndPropagatesAuthAndTraceHeaders() {
        MDC.put(TraceIds.MDC_KEY, "trace-runtime-001");
        List<RuntimeStreamEvent> received = new ArrayList<>();

        client.streamChat(samplePayload("s-1", "你好"), received::add);

        assertThat(capturedToken.get()).isEqualTo("internal-secret-123");
        assertThat(capturedTraceId.get()).isEqualTo("trace-runtime-001");
        assertThat(received).extracting(RuntimeStreamEvent::event)
            .containsExactly("status", "node_event", "delta", "delta", "done");
        assertThat(received.get(2).dataJson()).contains("你好，");
    }

    @Test
    void executesSyncTurnAndMapsNon2xxToBusinessException() {
        RuntimeTurnResult result = client.executeTurn(samplePayload("s-2", "正常消息"));
        assertThat(result.replyText()).isEqualTo("同步回复");
        assertThat(result.llmModelUsed()).isEqualTo("qwen-plus");

        assertThatThrownBy(() -> client.executeTurn(samplePayload("s-2", "trigger-500")))
            .isInstanceOf(AiBusinessException.class)
            .hasMessageContaining("502");
    }

    @Test
    void deletesRuntimeThreadBestEffort() {
        client.deleteThreadBestEffort("thread-99");
        assertThat(deletedThreadPath.get()).isEqualTo("/runtime/v1/threads/thread-99");
    }

    @Test
    void resumesInterruptedSubgraphAndMaps409Conflict() {
        RuntimeResumePayload okPayload = new RuntimeResumePayload(
            "s-3", "s-3", 1L, 101L, "MGR", "CONFIRM", null, null, null,
            Map.of(), Map.of(), List.of("AI:chat:use"), false, "jwt-1",
            samplePayload("s-3", "x").primaryModel(), null, List.of()
        );
        RuntimeTurnResult res = client.resumeChat(okPayload);
        assertThat(res.isExecuted()).isTrue();
        assertThat(res.auditId()).isEqualTo(42L);

        RuntimeResumePayload conflictPayload = new RuntimeResumePayload(
            "missing-thread", "missing-thread", 1L, 101L, "MGR", "CONFIRM", null, null, null,
            Map.of(), Map.of(), List.of("AI:chat:use"), false, "jwt-1",
            samplePayload("missing-thread", "x").primaryModel(), null, List.of()
        );
        assertThatThrownBy(() -> client.resumeChat(conflictPayload))
            .isInstanceOf(AiBusinessException.class)
            .hasMessageContaining("没有待恢复的工作流");
    }

    private static RuntimeChatPayload samplePayload(String sessionUuid, String message) {
        return new RuntimeChatPayload(
            sessionUuid,
            sessionUuid,
            101L,
            "MGR",
            message,
            "TEXT",
            List.of("AI:chat:use"),
            Map.of(),
            false,
            new RuntimeModelPayload(
                1L,
                "qwen",
                "OPENAI_COMPATIBLE",
                "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                "sk-test",
                Map.of()
            ),
            null
        );
    }
}
