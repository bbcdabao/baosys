package baosys.ai.infra.outbound;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.app.error.AiBusinessException;
import java.util.List;
import org.junit.jupiter.api.Test;

class OutboundPathGuardTest {

    @Test
    void blocksProtectedControlPlanePathsAndEncodedBypassAttempts() {
        List<String> blockedPaths = List.of(
            "/actuator/health",
            "/baosys-manager/actuator/env",
            "/internal/v1/executor/http",
            "/baosys-ai/internal/v1/executor/http",
            "/oauth2/jwks",
            "/.well-known/openid-configuration",
            "/%61ctuator/health",
            "/ACTUATOR/metrics"
        );
        for (String path : blockedPaths) {
            assertThatThrownBy(() -> OutboundPathGuard.validateBusinessPath(path, List.of(), "MGR"))
                .as("Expected path %s to be blocked", path)
                .isInstanceOf(AiBusinessException.class)
                .extracting("code")
                .isEqualTo("AI_403_102");
        }

        assertThatThrownBy(() -> OutboundPathGuard.validateBusinessPath("/v1/%2e%2e/actuator", List.of(), "MGR"))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_400_115");
    }

    @Test
    void enforcesAllowedPathPrefixesWhenConfigured() {
        List<String> prefixes = OutboundPathGuard.normalizeAllowedPathPrefixes(
            List.of("/v1/orders/", "/v1/customers", "/v1/orders")
        );
        assertThat(prefixes).containsExactly("/v1/orders", "/v1/customers");

        assertThatCode(() -> OutboundPathGuard.validateBusinessPath("/v1/orders/1001?detail=1", prefixes, "OMS"))
            .doesNotThrowAnyException();
        assertThatCode(() -> OutboundPathGuard.validateBusinessPath("/v1/customers", prefixes, "OMS"))
            .doesNotThrowAnyException();

        assertThatThrownBy(() -> OutboundPathGuard.validateBusinessPath("/v1/orders-admin/1", prefixes, "OMS"))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_403_103");
        assertThatThrownBy(() -> OutboundPathGuard.validateBusinessPath("/v2/orders", prefixes, "OMS"))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_403_103");
    }

    @Test
    void validatesResolvedUrlRelativeToBaseUrl() {
        assertThatCode(() -> OutboundPathGuard.validateResolvedUrl(
            "http://10.0.0.1:9090/baosys-manager/v1/users?page=0",
            "http://10.0.0.1:9090/baosys-manager",
            List.of("/v1"),
            "MGR"
        )).doesNotThrowAnyException();

        assertThatThrownBy(() -> OutboundPathGuard.validateResolvedUrl(
            "http://10.0.0.1:9090/baosys-manager/actuator/health",
            "http://10.0.0.1:9090/baosys-manager",
            List.of(),
            "MGR"
        ))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_403_102");
    }

    @Test
    void normalizesContextAndHealthCheckPaths() {
        assertThat(OutboundPathGuard.normalizeContextPath(" /baosys-manager/ ")).isEqualTo("/baosys-manager");
        assertThat(OutboundPathGuard.normalizeContextPath("/")).isNull();
        assertThat(OutboundPathGuard.normalizeHealthCheckPath("/actuator/health?probe=1"))
            .isEqualTo("/actuator/health?probe=1");

        assertThatThrownBy(() -> OutboundPathGuard.normalizeAllowedPathPrefixes(List.of("/actuator")))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_400_115");
    }
}
