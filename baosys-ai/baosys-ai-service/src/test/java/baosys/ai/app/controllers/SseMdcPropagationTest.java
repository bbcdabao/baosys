package baosys.ai.app.controllers;

import baosys.ai.app.services.ChatWorkflowAppService;
import baosys.ai.app.services.LangGraphChatGateway;
import baosys.ai.app.services.VoiceAppService;
import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.InputMode;
import baosys.ai.api.module.payloads.TtsSynthesizeRequest;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.common.web.TraceIds;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * 验证 SSE 虚拟线程执行时能正确透传请求线程的 MDC traceId。
 */
class SseMdcPropagationTest {

    @BeforeEach
    void setUp() {
        Jwt jwt = new Jwt(
            "test-token",
            Instant.now(),
            Instant.now().plusSeconds(300),
            Map.of("alg", "RS256"),
            Map.of("sub", "1", "account_id", "101")
        );
        var auth = new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("AI:chat:use")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void chatStreamPropagatesMdcTraceIdToVirtualThread() throws InterruptedException {
        AtomicReference<String> capturedTraceId = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        ChatWorkflowAppService stubService = new ChatWorkflowAppService(
            null, null, null, null, null, null, null, null, null
        ) {
            @Override
            public ChatTurnResponse handleTurn(
                long accountId,
                String bearerToken,
                Set<String> userPermissions,
                ChatTurnRequest request
            ) {
                capturedTraceId.set(TraceIds.current());
                latch.countDown();
                return new ChatTurnResponse("sess-1", "ok", null, false, null, null, null, null, null);
            }
        };

        MDC.put(TraceIds.MDC_KEY, "trace-chat-12345");
        new ChatController(stubService).streamTurn(
            new ChatTurnRequest("sess-1", "AI", "hello", InputMode.TEXT, null, false)
        );

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(capturedTraceId.get()).isEqualTo("trace-chat-12345");
    }

    @Test
    void langGraphStreamPropagatesMdcTraceIdToVirtualThread() throws InterruptedException {
        AtomicReference<String> capturedTraceId = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        LangGraphChatGateway stubGateway = new LangGraphChatGateway(null, null, null, null, null) {
            @Override
            public boolean shouldHandle(long accountId, ChatTurnRequest request) {
                return true;
            }

            @Override
            public void streamTurn(
                long accountId,
                String bearerToken,
                Set<String> permissions,
                ChatTurnRequest request,
                StreamSink sink
            ) {
                capturedTraceId.set(TraceIds.current());
                sink.onDone(new ChatTurnResponse("sess-lg", "ok", null, false, null, null, null, null, "qwen-plus"));
                latch.countDown();
            }
        };

        MDC.put(TraceIds.MDC_KEY, "trace-langgraph-99999");
        new ChatController(null, stubGateway).streamTurn(
            new ChatTurnRequest("sess-lg", "AI", "hello", InputMode.TEXT, null, false)
        );

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(capturedTraceId.get()).isEqualTo("trace-langgraph-99999");
    }

    @Test
    void voiceStreamPropagatesMdcTraceIdToVirtualThread() throws InterruptedException {
        AtomicReference<String> capturedTraceId = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        VoiceAppService stubService = new VoiceAppService(null, List.of(), List.of()) {
            @Override
            public void synthesizeStream(
                TtsSynthesizeRequest request,
                Consumer<VoiceAppService.StreamAudioChunk> chunkConsumer
            ) {
                capturedTraceId.set(TraceIds.current());
                latch.countDown();
            }
        };

        MDC.put(TraceIds.MDC_KEY, "trace-voice-67890");
        new VoiceController(stubService).synthesizeStream(
            new TtsSynthesizeRequest("测试语音", null, null, null)
        );

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(capturedTraceId.get()).isEqualTo("trace-voice-67890");
    }
}
