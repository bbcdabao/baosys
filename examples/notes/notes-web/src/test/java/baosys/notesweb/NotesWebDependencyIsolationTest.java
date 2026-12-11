package baosys.notesweb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NotesWebDependencyIsolationTest {

    @Test
    void excludesServletMvcTomcatAndManagerFromGatewayClasspath() {
        for (String banned : new String[] {
            "jakarta.servlet.Servlet",
            "org.springframework.web.servlet.DispatcherServlet",
            "org.apache.catalina.startup.Tomcat",
            "baosys.common.resource.security.ResourceServerSecurityConfiguration",
            "baosys.manager.ManagerApplication"
        }) {
            assertThat(isPresent(banned)).as("Class must not be on classpath: %s", banned).isFalse();
        }
    }

    private static boolean isPresent(String className) {
        try {
            Class.forName(className, false, NotesWebDependencyIsolationTest.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
