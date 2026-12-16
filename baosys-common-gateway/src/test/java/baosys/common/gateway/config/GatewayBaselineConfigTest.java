package baosys.common.gateway.config;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.gateway.security.GatewaySecurityProperties;
import baosys.common.gateway.web.SpaProperties;
import ch.qos.logback.classic.Logger;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

class GatewayBaselineConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ GatewaySecurityProperties.class, SpaProperties.class })
    static class PropertiesTestApp {}

    @Test
    void singleGatewayImportLoadsOperationsLoggingJwtAndGatewayDefaults(@TempDir Path tempDir)
        throws Exception {
        Path config = tempDir.resolve("application.yml");
        Path logFile = tempDir.resolve("baosys-demo-web.log");
        Files.writeString(
            config,
            """
            spring:
              application:
                name: baosys-demo-web
              config:
                import: classpath:baosys/gateway.yml
            baosys:
              spa:
                base-path: /baosys-demo
            """
        );

        var app = new SpringApplication(PropertiesTestApp.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (
            var context = app.run(
                "--spring.config.location=" + config.toUri(),
                "--logging.file.name=" + logFile.toAbsolutePath()
            )
        ) {
            var env = context.getEnvironment();
            assertThat(env.getProperty("server.shutdown")).isEqualTo("graceful");
            assertThat(env.getProperty("logging.config"))
                .isEqualTo("classpath:baosys/logging/logback-spring.xml");
            assertThat(env.getProperty("server.forward-headers-strategy")).isEqualTo("none");
            assertThat(env.getProperty("server.compression.enabled", Boolean.class)).isTrue();
            assertThat(
                env.getProperty(
                    "spring.cloud.gateway.server.webflux.httpserver.customizer-enabled",
                    Boolean.class
                )
            ).isTrue();
            assertThat(
                env.getProperty("spring.cloud.gateway.server.webflux.forwarded.enabled", Boolean.class)
            ).isFalse();
            assertThat(
                env.getProperty("spring.cloud.gateway.server.webflux.x-forwarded.enabled", Boolean.class)
            ).isTrue();
            assertThat(
                env.getProperty(
                    "spring.cloud.gateway.server.webflux.x-forwarded.prefix-enabled",
                    Boolean.class
                )
            ).isFalse();
            assertThat(
                env.getProperty("spring.security.oauth2.resourceserver.jwt.jws-algorithms[0]")
            ).isEqualTo("RS256");
            assertThat(
                env.getProperty("spring.security.oauth2.resourceserver.jwt.audiences[0]")
            ).isEqualTo("def");

            var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
            assertThat(root.getAppender("CONSOLE")).isNotNull();
            assertThat(root.getAppender("FILE")).isNotNull();

            assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                .isEqualTo("health,info,metrics,gateway");
            assertThat(env.getProperty("management.endpoint.gateway.access"))
                .isEqualTo("read-only");
            assertThat(
                env.getProperty("management.endpoint.health.probes.enabled", Boolean.class)
            ).isTrue();

            var security = context.getBean(GatewaySecurityProperties.class);
            assertThat(security.isCsrfEnabled()).isFalse();
            assertThat(security.getCsrfCookieName()).isEqualTo("BAOSYS-XSRF-TOKEN");
            assertThat(security.getPermitAllPaths()).containsExactly(
                "/api/baosys-manager/v1/browser-auth/**",
                "/actuator/health/**",
                "/actuator/info"
            );
            assertThat(env.getProperty("spring.cloud.gateway.server.webflux.routes[0].id"))
                .isEqualTo("baosys-manager");
            assertThat(env.getProperty("spring.cloud.gateway.server.webflux.routes[0].uri"))
                .isEqualTo("http://localhost:9090");
            assertThat(env.getProperty("spring.cloud.gateway.server.webflux.routes[1].id"))
                .isEqualTo("baosys-ai");
            assertThat(env.getProperty("spring.cloud.gateway.server.webflux.routes[1].uri"))
                .isEqualTo("http://localhost:9092");
            assertThat(security.getAccessRules())
                .extracting(
                    GatewaySecurityProperties.RoutePermission::getPath,
                    GatewaySecurityProperties.RoutePermission::getPermission
                )
                .containsExactly(
                    org.assertj.core.groups.Tuple.tuple("/api/baosys-manager/v1/users/me", null),
                    org.assertj.core.groups.Tuple.tuple("/api/baosys-manager/v1/systems", null),
                    org.assertj.core.groups.Tuple.tuple("/api/baosys-manager/**", "MGR"),
                    org.assertj.core.groups.Tuple.tuple("/api/baosys-ai/**", "AI")
                );

            var spa = context.getBean(SpaProperties.class);
            assertThat(spa.isEnabled()).isTrue();
            assertThat(spa.getBasePath()).isEqualTo("/baosys-demo");
            assertThat(spa.getResourceLocation()).isEqualTo("classpath:/static/");
            assertThat(spa.getFallback().isEnabled()).isTrue();
            assertThat(spa.getFallback().getExcludedPrefixes()).containsExactly("baosys-");
        } finally {
            releaseFileAppender();
        }
    }

    @Test
    void laterYamlDocumentOverridesPermitAllPathsList(@TempDir Path tempDir) throws Exception {
        Path config = tempDir.resolve("application.yml");
        Path logFile = tempDir.resolve("baosys-manager-web.log");
        Files.writeString(
            config,
            """
            spring:
              config:
                import: classpath:baosys/gateway.yml
            ---
            baosys:
              security:
                gateway:
                  permit-all-paths:
                    - /api/baosys-manager/v1/browser-auth/**
                    - /actuator/health/**
                    - /actuator/info
            """
        );

        var app = new SpringApplication(PropertiesTestApp.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (
            var context = app.run(
                "--spring.config.location=" + config.toUri(),
                "--logging.file.name=" + logFile.toAbsolutePath()
            )
        ) {
            var security = context.getBean(GatewaySecurityProperties.class);
            assertThat(security.getPermitAllPaths()).containsExactly(
                "/api/baosys-manager/v1/browser-auth/**",
                "/actuator/health/**",
                "/actuator/info"
            );
        } finally {
            releaseFileAppender();
        }
    }

    private static void releaseFileAppender() {
        var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        var fileAppender = root.getAppender("FILE");
        if (fileAppender != null) {
            fileAppender.stop();
            root.detachAppender(fileAppender);
        }
    }
}
