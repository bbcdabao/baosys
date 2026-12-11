package baosys.common.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import static org.assertj.core.api.Assertions.assertThat;

class DependencyIsolationTest {
    @Test
    void gatewayHasOnlyReactiveAdapters() {
        var loader = getClass().getClassLoader();
        for (String resource : new String[]{
            "org/springframework/web/servlet/DispatcherServlet.class",
            "jakarta/servlet/Servlet.class",
            "baosys/common/resource/web/ServletTraceFilter.class",
            "baosys/common/resource/web/AbstractServletApiExceptionHandler.class",
            "baosys/common/resource/security/ServletApiSecurityHandler.class",
            "baosys/common/resource/autoconfigure/MvcAsyncAutoConfiguration.class",
            "baosys/common/resource/security/JwtAccountId.class",
            "baosys/common/resource/security/ResourceSecurityProperties.class"
        }) {
            assertThat(loader.getResource(resource)).as(resource).isNull();
        }
        assertThat(ImportCandidates.load(AutoConfiguration.class, loader))
            .contains("baosys.common.gateway.autoconfigure.ReactiveTraceAutoConfiguration",
                "baosys.common.gateway.autoconfigure.ReactiveApiAutoConfiguration",
                "baosys.common.gateway.autoconfigure.SpaWebAutoConfiguration")
            .doesNotContain("baosys.common.resource.autoconfigure.ServletTraceAutoConfiguration",
                "baosys.common.resource.autoconfigure.MvcAsyncAutoConfiguration");
    }
}
