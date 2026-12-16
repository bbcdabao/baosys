package baosys.common.resource.config;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.resource.security.ResourceSecurityProperties;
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

class ResourceBaselineConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ResourceSecurityProperties.class)
    static class PropertiesTestApp {}

    @Test
    void singleResourceImportLoadsOperationsLoggingJwtAndResourceDefaults(@TempDir Path tempDir)
        throws Exception {
        Path config = tempDir.resolve("application.yml");
        Path logFile = tempDir.resolve("baosys-demo.log");
        Files.writeString(
            config,
            """
            spring:
              application:
                name: baosys-demo
              config:
                import: classpath:baosys/resource.yml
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
            assertThat(env.getProperty("spring.threads.virtual.enabled", Boolean.class)).isTrue();
            assertThat(env.getProperty("logging.config"))
                .isEqualTo("classpath:baosys/logging/logback-spring.xml");
            assertThat(
                env.getProperty("spring.security.oauth2.resourceserver.jwt.jws-algorithms[0]")
            ).isEqualTo("RS256");
            assertThat(
                env.getProperty("spring.security.oauth2.resourceserver.jwt.audiences[0]")
            ).isEqualTo("def");

            var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
            assertThat(root.getAppender("CONSOLE")).isNotNull();
            assertThat(root.getAppender("FILE")).isNotNull();

            var security = context.getBean(ResourceSecurityProperties.class);
            assertThat(security.getPermitAllPaths())
                .containsExactly("/actuator/health/**", "/actuator/info");
        } finally {
            releaseFileAppender();
        }
    }

    @Test
    void laterYamlDocumentOverridesPermitAllPathsList(@TempDir Path tempDir) throws Exception {
        Path config = tempDir.resolve("application.yml");
        Path logFile = tempDir.resolve("baosys-manager.log");
        Files.writeString(
            config,
            """
            spring:
              config:
                import: classpath:baosys/resource.yml
            ---
            baosys:
              security:
                resource:
                  permit-all-paths:
                    - /actuator/health/**
                    - /actuator/info
                    - /swagger-ui/**
                    - /v3/api-docs/**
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
            var security = context.getBean(ResourceSecurityProperties.class);
            assertThat(security.getPermitAllPaths()).containsExactly(
                "/actuator/health/**",
                "/actuator/info",
                "/swagger-ui/**",
                "/v3/api-docs/**"
            );
        } finally {
            releaseFileAppender();
        }
    }

    @Test
    void optionalPostgresImportLoadsDatasourceAndFlywayDefaults(@TempDir Path tempDir)
        throws Exception {
        Path config = tempDir.resolve("application.yml");
        Path logFile = tempDir.resolve("baosys-db-demo.log");
        Files.writeString(
            config,
            """
            spring:
              application:
                name: baosys-db-demo
              config:
                import:
                  - classpath:baosys/resource.yml
                  - classpath:baosys/postgres.yml
              datasource:
                hikari:
                  schema: demo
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
            assertThat(env.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://localhost:5432/app_db");
            assertThat(env.getProperty("spring.datasource.hikari.schema")).isEqualTo("demo");
            assertThat(env.getProperty("spring.flyway.enabled", Boolean.class)).isTrue();
            assertThat(env.getProperty("spring.flyway.create-schemas", Boolean.class)).isTrue();
            assertThat(env.getProperty("spring.flyway.locations"))
                .isEqualTo("classpath:db/migration");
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
