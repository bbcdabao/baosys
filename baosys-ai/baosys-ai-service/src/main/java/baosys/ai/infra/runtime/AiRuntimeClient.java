package baosys.ai.infra.runtime;

import baosys.ai.api.module.responses.KnowledgeSearchResult;
import baosys.ai.api.module.responses.WorkflowDryRunResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.common.web.TraceIds;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 纯 JDK {@link HttpClient} 实现的 {@code baosys-ai-runtime} 内网通信客户端（严禁引入 WebFlux）。
 *
 * <p>支持逐帧流式消费 LangGraph SSE 事件、同步回合调用以及 Checkpointer 线程清理，
 * 所有请求自动携带 {@code X-Internal-Token} 与 {@code X-Trace-Id}。</p>
 */
@Component
public class AiRuntimeClient {

    public static final String HEADER_INTERNAL_TOKEN = "X-Internal-Token";
    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    private static final Logger LOG = LoggerFactory.getLogger(AiRuntimeClient.class);

    private final AiRuntimeProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public AiRuntimeClient(AiRuntimeProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(Math.max(1000, properties.getConnectTimeoutMs())))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    /**
     * 发起流式对话请求并逐帧实时回调 SSE 事件。
     */
    public void streamChat(RuntimeChatPayload payload, Consumer<RuntimeStreamEvent> eventConsumer) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/chat/stream")
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();

        try {
            HttpResponse<InputStream> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofInputStream()
            );
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                String errorBody = readBodySafely(response.body());
                LOG.warn(
                    "AI runtime stream returned non-2xx status={}, body={}",
                    status,
                    truncate(errorBody, 300)
                );
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_010",
                    "LangGraph 执行引擎响应异常（HTTP " + status + "）"
                );
            }

            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8)
            )) {
                parseSseStream(reader, eventConsumer);
            }
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_010",
                "LangGraph 执行引擎请求被中断"
            );
        } catch (IOException ex) {
            LOG.warn("Failed to stream from AI runtime url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎，请检查 baosys-ai-runtime 服务是否已启动"
            );
        }
    }

    /**
     * 发起同步单轮对话请求。
     */
    public RuntimeTurnResult executeTurn(RuntimeChatPayload payload) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/chat/turn")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();

        try {
            HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                LOG.warn(
                    "AI runtime turn returned non-2xx status={}, body={}",
                    status,
                    truncate(response.body(), 300)
                );
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_010",
                    "LangGraph 执行引擎响应异常（HTTP " + status + "）"
                );
            }
            return objectMapper.readValue(response.body(), RuntimeTurnResult.class);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_010",
                "LangGraph 执行引擎请求被中断"
            );
        } catch (IOException ex) {
            LOG.warn("Failed to invoke AI runtime url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎，请检查 baosys-ai-runtime 服务是否已启动"
            );
        }
    }

    /**
     * 恢复挂起中的 LangGraph 子图断点（{@code Command(resume=...)}）。
     */
    public RuntimeTurnResult resumeChat(RuntimeResumePayload payload) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/chat/resume")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();

        try {
            HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int status = response.statusCode();
            if (status == 409) {
                throw new AiBusinessException(
                    HttpStatus.CONFLICT,
                    "AI_409_301",
                    "当前会话没有待恢复的工作流，请重新发起指令"
                );
            }
            if (status < 200 || status >= 300) {
                LOG.warn(
                    "AI runtime resume returned non-2xx status={}, body={}",
                    status,
                    truncate(response.body(), 300)
                );
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_010",
                    "LangGraph 执行引擎恢复异常（HTTP " + status + "）"
                );
            }
            return objectMapper.readValue(response.body(), RuntimeTurnResult.class);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_010",
                "LangGraph 执行引擎请求被中断"
            );
        } catch (IOException ex) {
            LOG.warn("Failed to resume AI runtime url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎，请检查 baosys-ai-runtime 服务是否已启动"
            );
        }
    }

    /**
     * 触发执行面对指定知识库文档执行解析、切片与向量化索引。
     */
    public RuntimeKbIngestResult ingestKnowledgeDocument(RuntimeKbIngestPayload payload) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/kb/ingest")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();
        try {
            HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                LOG.warn("AI runtime KB ingest returned status={}, body={}", status, truncate(response.body(), 300));
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_020",
                    "知识库文档向量化摄取失败（HTTP " + status + "）"
                );
            }
            return objectMapper.readValue(response.body(), RuntimeKbIngestResult.class);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_503_010", "知识库索引请求被中断");
        } catch (IOException ex) {
            LOG.warn("Failed to call AI runtime KB ingest url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎进行文档向量化"
            );
        }
    }

    /**
     * 调用执行面执行权限前置过滤的混合知识库检索（pgvector + 全文 + 可选 Rerank）。
     */
    public KnowledgeSearchResult searchKnowledge(RuntimeKbSearchPayload payload) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/kb/search")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();
        try {
            HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                LOG.warn("AI runtime KB search returned status={}, body={}", status, truncate(response.body(), 300));
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_021",
                    "知识库混合检索失败（HTTP " + status + "）"
                );
            }
            return objectMapper.readValue(response.body(), KnowledgeSearchResult.class);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_503_010", "知识库检索请求被中断");
        } catch (IOException ex) {
            LOG.warn("Failed to call AI runtime KB search url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎执行知识库检索"
            );
        }
    }

    /**
     * 调用执行面对可视化工作流草稿或已发布版本执行沙箱试运行（Dry-Run）。
     */
    public WorkflowDryRunResponse dryRunWorkflow(RuntimeWorkflowDryRunPayload payload) {
        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = newRequestBuilder("/runtime/v1/workflows/dry-run")
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
            .build();
        try {
            HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
            );
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                LOG.warn("AI runtime workflow dry-run returned status={}, body={}", status, truncate(response.body(), 300));
                throw new AiBusinessException(
                    HttpStatus.BAD_GATEWAY,
                    "AI_502_030",
                    "工作流沙箱调试失败（HTTP " + status + "）"
                );
            }
            return objectMapper.readValue(response.body(), WorkflowDryRunResponse.class);
        } catch (AiBusinessException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiBusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_503_010", "工作流沙箱调试请求被中断");
        } catch (IOException ex) {
            LOG.warn("Failed to call AI runtime workflow dry-run url={}", properties.getBaseUrl(), ex);
            throw new AiBusinessException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "AI_503_011",
                "无法连接 LangGraph 执行引擎进行沙箱调试"
            );
        }
    }

    /**
     * 尽力通知执行面删除对应会话的 Checkpointer 线程快照。
     */
    public void deleteThreadBestEffort(String threadId) {
        if (threadId == null || threadId.isBlank()) {
            return;
        }
        String encoded = URLEncoder.encode(threadId, StandardCharsets.UTF_8);
        HttpRequest request = newRequestBuilder("/runtime/v1/threads/" + encoded)
            .DELETE()
            .build();
        try {
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 400) {
                LOG.warn(
                    "AI runtime thread cleanup returned status={} for threadId={}",
                    response.statusCode(),
                    threadId
                );
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while cleaning AI runtime threadId={}", threadId);
        } catch (IOException ex) {
            LOG.warn("AI runtime thread cleanup skipped for threadId={}: {}", threadId, ex.getMessage());
        }
    }

    private HttpRequest.Builder newRequestBuilder(String path) {
        String normalizedBase = properties.getBaseUrl() == null
            ? "http://127.0.0.1:9093"
            : properties.getBaseUrl().trim().replaceAll("/+$", "");
        HttpRequest.Builder builder = HttpRequest.newBuilder()
            .uri(URI.create(normalizedBase + path))
            .timeout(Duration.ofMillis(Math.max(5_000, properties.getReadTimeoutMs())));

        String token = properties.getInternalToken();
        if (token != null && !token.isBlank()) {
            builder.header(HEADER_INTERNAL_TOKEN, token.trim());
        }
        String traceId = TraceIds.current();
        if (traceId != null && !traceId.isBlank()) {
            builder.header(HEADER_TRACE_ID, traceId);
        }
        return builder;
    }

    private static void parseSseStream(
        BufferedReader reader,
        Consumer<RuntimeStreamEvent> eventConsumer
    ) throws IOException {
        String currentEvent = "message";
        StringBuilder dataBuilder = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.isEmpty()) {
                if (dataBuilder.length() > 0) {
                    eventConsumer.accept(new RuntimeStreamEvent(currentEvent, dataBuilder.toString()));
                    dataBuilder.setLength(0);
                }
                currentEvent = "message";
                continue;
            }
            if (line.startsWith(":")) {
                continue;
            }
            if (line.startsWith("event:")) {
                currentEvent = line.substring(6).trim();
            } else if (line.startsWith("data:")) {
                if (dataBuilder.length() > 0) {
                    dataBuilder.append('\n');
                }
                String value = line.substring(5);
                dataBuilder.append(value.startsWith(" ") ? value.substring(1) : value);
            }
        }
        if (dataBuilder.length() > 0) {
            eventConsumer.accept(new RuntimeStreamEvent(currentEvent, dataBuilder.toString()));
        }
    }

    private static String readBodySafely(InputStream stream) {
        if (stream == null) {
            return "";
        }
        try (InputStream in = stream) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static String truncate(String raw, int maxLen) {
        if (raw == null || raw.length() <= maxLen) {
            return raw == null ? "" : raw;
        }
        return raw.substring(0, maxLen) + "...";
    }
}
