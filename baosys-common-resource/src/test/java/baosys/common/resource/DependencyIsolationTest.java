package baosys.common.resource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import static org.assertj.core.api.Assertions.assertThat;

class DependencyIsolationTest {
    @Test
    void resourceHasOnlyServletAdapters() {
        var loader = getClass().getClassLoader();
        for (String resource : new String[]{
            "org/springframework/web/reactive/DispatcherHandler.class",
            "reactor/core/publisher/Mono.class", "io/micrometer/context/ContextRegistry.class",
            "baosys/common/gateway/web/ReactiveTraceFilter.class",
            "baosys/common/gateway/web/ReactiveApiExceptionHandler.class",
            "baosys/common/gateway/security/ReactiveApiSecurityHandler.class",
            "baosys/common/gateway/autoconfigure/SpaWebAutoConfiguration.class",
            "baosys/common/gateway/security/GatewaySecurityProperties.class"
        }) {
            assertThat(loader.getResource(resource)).as(resource).isNull();
        }
        assertThat(ImportCandidates.load(AutoConfiguration.class, loader))
            .contains("baosys.common.resource.autoconfigure.ServletTraceAutoConfiguration",
                "baosys.common.resource.autoconfigure.MvcAsyncAutoConfiguration")
            .doesNotContain("baosys.common.gateway.autoconfigure.ReactiveTraceAutoConfiguration",
                "baosys.common.gateway.autoconfigure.ReactiveApiAutoConfiguration",
                "baosys.common.gateway.autoconfigure.SpaWebAutoConfiguration");
    }
}
