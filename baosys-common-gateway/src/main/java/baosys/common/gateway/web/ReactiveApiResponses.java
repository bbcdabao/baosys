package baosys.common.gateway.web;

import baosys.common.web.ApiErrors;
import baosys.common.web.TraceIds;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * 响应式错误序列化，不依赖 Spring Security。
 */
public final class ReactiveApiResponses {

    private ReactiveApiResponses() {}

    public static Mono<Void> write(ServerWebExchange exchange, int status, ObjectMapper mapper) {
        var response = exchange.getResponse();
        if (response.isCommitted()) {
            return Mono.empty();
        }
        String traceId = ReactiveTraceFilter.traceId(exchange);
        try {
            byte[] body = mapper.writeValueAsBytes(ApiErrors.response(status, traceId));
            response.setStatusCode(HttpStatusCode.valueOf(status));
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            response.getHeaders().setContentLength(body.length);
            response.getHeaders().set(TraceIds.HEADER_NAME, traceId);
            if (HttpMethod.HEAD.equals(exchange.getRequest().getMethod())) {
                return response.setComplete();
            }
            return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
        } catch (JacksonException ex) {
            return Mono.error(ex);
        }
    }
}
