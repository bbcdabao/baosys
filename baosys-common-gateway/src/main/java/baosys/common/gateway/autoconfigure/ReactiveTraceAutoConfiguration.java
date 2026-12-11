package baosys.common.gateway.autoconfigure;

import baosys.common.web.TraceIds;
import baosys.common.gateway.web.ReactiveTraceFilter;
import io.micrometer.context.ContextRegistry;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.server.WebFilter;
import reactor.core.publisher.Hooks;

/**
 * Reactor Context 与 MDC 的自动传播，仅在响应式 Web 应用启用。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
@ConditionalOnClass({WebFilter.class, Hooks.class, ContextRegistry.class})
public class ReactiveTraceAutoConfiguration {

    public ReactiveTraceAutoConfiguration() {
        ContextRegistry.getInstance().registerThreadLocalAccessor(TraceIds.MDC_KEY,
            () -> MDC.get(TraceIds.MDC_KEY), value -> MDC.put(TraceIds.MDC_KEY, value),
            () -> MDC.remove(TraceIds.MDC_KEY));
        Hooks.enableAutomaticContextPropagation();
    }

    @Bean
    @ConditionalOnMissingBean
    ReactiveTraceFilter reactiveTraceFilter() {
        return new ReactiveTraceFilter();
    }
}
