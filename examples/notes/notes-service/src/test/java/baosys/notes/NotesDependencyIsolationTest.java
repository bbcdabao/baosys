package baosys.notes;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NotesDependencyIsolationTest {

    @Test
    void excludesWebFluxAndManagerServiceFromClasspath() {
        for (String banned : new String[] {
            "org.springframework.web.reactive.DispatcherHandler",
            "reactor.core.publisher.Mono",
            "baosys.common.gateway.security.GatewaySecurityFilterChainConfiguration",
            "baosys.manager.ManagerApplication",
            "baosys.manager.infra.database.mapper.UserInfoMapper"
        }) {
            assertThat(isPresent(banned)).as("Class must not be on classpath: %s", banned).isFalse();
        }
    }

    private static boolean isPresent(String className) {
        try {
            Class.forName(className, false, NotesDependencyIsolationTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
