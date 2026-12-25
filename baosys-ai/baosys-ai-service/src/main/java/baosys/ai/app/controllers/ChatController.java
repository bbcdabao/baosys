package baosys.ai.app.controllers;

import baosys.ai.api.module.contract.ChatApi;
import baosys.ai.api.module.payloads.ChatTurnRequest;
import baosys.ai.api.module.payloads.SubmitSecureSlotRequest;
import baosys.ai.api.module.payloads.SubmitWidgetInputRequest;
import baosys.ai.api.module.responses.ChatTurnResponse;
import baosys.ai.api.module.responses.ConversationDetailResponse;
import baosys.ai.api.module.responses.ConversationSummaryResponse;
import baosys.ai.api.module.responses.KnowledgeCitation;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.app.services.LangGraphChatGateway;
import baosys.common.api.ApiResponse;
import baosys.common.concurrent.MdcTaskDecorator;
import baosys.common.web.TraceIds;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 多轮智能对话与工作流控制器（统一委托 LangGraph 执行面，同时支持同步 JSON 与纯 Servlet SSE 真流式响应）。
 */
@RestController
@RequestMapping(ChatApi.PREFIX)
public class ChatController implements ChatApi {

    private static final Logger LOG = LoggerFactory.getLogger(ChatController.class);
    private static final long SSE_TIMEOUT_MS = 120_000L;
    private static final MdcTaskDecorator MDC_DECORATOR = new MdcTaskDecorator();

    private final LangGraphChatGateway langGraphGateway;

    public ChatController(LangGraphChatGateway langGraphGateway) {
        this.langGraphGateway = langGraphGateway;
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<List<ConversationSummaryResponse>> listSessions(int limit) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(langGraphGateway.listSessions(accountId, limit), TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ConversationDetailResponse> getSession(String sessionUuid) {
        long accountId = CurrentAccount.requireAccountId();
        return ApiResponse.success(
            langGraphGateway.getSession(accountId, sessionUuid),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<Void> deleteSession(String sessionUuid) {
        long accountId = CurrentAccount.requireAccountId();
        langGraphGateway.deleteSession(accountId, sessionUuid);
        return ApiResponse.success(null, TraceIds.current());
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> sendTurn(ChatTurnRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.handleTurn(accountId, bearerToken, permissions, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> submitSecureSlot(
        String sessionUuid,
        SubmitSecureSlotRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.submitSecureSlot(accountId, bearerToken, permissions, sessionUuid, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> submitWidgetInput(
        String sessionUuid,
        SubmitWidgetInputRequest request
    ) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.submitWidgetInput(accountId, bearerToken, permissions, sessionUuid, request),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> reopenSlotForEdit(
        String sessionUuid,
        String slotKey
    ) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.reopenSlotForEdit(accountId, bearerToken, permissions, sessionUuid, slotKey),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> confirmExecution(String sessionUuid) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.confirmExecution(accountId, bearerToken, permissions, sessionUuid),
            TraceIds.current()
        );
    }

    @Override
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public ApiResponse<ChatTurnResponse> cancelWorkflow(String sessionUuid) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        return ApiResponse.success(
            langGraphGateway.cancelWorkflow(accountId, bearerToken, permissions, sessionUuid),
            TraceIds.current()
        );
    }

    /**
     * 纯 Servlet {@link SseEmitter} 真流式对话端点，逐帧转发 LangGraph 执行面事件。
     */
    @PostMapping(path = "/turns/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @PreAuthorize("hasAuthority('AI:chat:use')")
    public SseEmitter streamTurn(@Valid @RequestBody ChatTurnRequest request) {
        long accountId = CurrentAccount.requireAccountId();
        String bearerToken = CurrentAccount.requireBearerToken();
        Set<String> permissions = CurrentAccount.currentPermissions();
        String traceId = TraceIds.current();

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        Thread.ofVirtual().name("ai-chat-sse").start(MDC_DECORATOR.decorate(() -> {
            try {
                streamViaLangGraph(emitter, accountId, bearerToken, permissions, request, traceId);
            } catch (AiBusinessException ex) {
                sendErrorAndComplete(emitter, ex.getCode(), ex.getMessage(), traceId);
            } catch (Exception ex) {
                LOG.warn("SSE chat stream failed, traceId={}", traceId, ex);
                sendErrorAndComplete(emitter, "AI_500_001", "对话处理失败，请重试", traceId);
            }
        }));
        return emitter;
    }

    private void streamViaLangGraph(
        SseEmitter emitter,
        long accountId,
        String bearerToken,
        Set<String> permissions,
        ChatTurnRequest request,
        String traceId
    ) {
        langGraphGateway.streamTurn(
            accountId,
            bearerToken,
            permissions,
            request,
            new LangGraphChatGateway.StreamSink() {
                @Override
                public void onStatus(Map<String, Object> statusPayload) {
                    sendQuietly(emitter, "status", statusPayload);
                }

                @Override
                public void onNodeEvent(Map<String, Object> nodePayload) {
                    sendQuietly(emitter, "node_event", nodePayload);
                }

                @Override
                public void onInterrupt(Map<String, Object> interruptPayload) {
                    sendQuietly(emitter, "interrupt", interruptPayload);
                }

                @Override
                public void onCitations(List<KnowledgeCitation> citations) {
                    sendQuietly(emitter, "citation", citations);
                }

                @Override
                public void onDelta(String text) {
                    sendQuietly(emitter, "delta", Map.of("text", text));
                }

                @Override
                public void onDone(ChatTurnResponse response) {
                    sendQuietly(emitter, "done", response);
                    emitter.complete();
                }

                @Override
                public void onError(String code, String message, String errTraceId) {
                    sendErrorAndComplete(
                        emitter,
                        code,
                        message,
                        errTraceId == null || errTraceId.isBlank() ? traceId : errTraceId
                    );
                }
            }
        );
    }

    private static void sendQuietly(SseEmitter emitter, String eventName, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(payload));
        } catch (IOException ex) {
            throw new IllegalStateException("Client disconnected during SSE stream", ex);
        }
    }

    private static void sendErrorAndComplete(
        SseEmitter emitter,
        String code,
        String message,
        String traceId
    ) {
        try {
            emitter.send(SseEmitter.event().name("error").data(Map.of(
                "code", code,
                "message", message == null ? "服务异常" : message,
                "traceId", traceId == null ? "" : traceId
            )));
            emitter.complete();
        } catch (IOException ignored) {
            emitter.completeWithError(ignored);
        }
    }
}
