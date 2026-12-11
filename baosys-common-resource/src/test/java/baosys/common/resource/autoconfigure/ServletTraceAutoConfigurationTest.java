package baosys.common.resource.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.common.resource.web.ServletTraceFilter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

class ServletTraceAutoConfigurationTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ServletTraceAutoConfiguration.class));

    @Test
    void isDiscoverableAndRegistersSingleServletFilter() {
        assertThat(ImportCandidates.load(AutoConfiguration.class, getClass().getClassLoader()))
            .contains(ServletTraceAutoConfiguration.class.getName());
        runner.run(context -> assertThat(context).hasNotFailed().hasSingleBean(ServletTraceFilter.class));
    }

    @Test
    void backsOffForApplicationFilter() {
        var custom = new ServletTraceFilter();
        runner.withBean("customServletTraceFilter", ServletTraceFilter.class, () -> custom).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(ServletTraceFilter.class);
            assertThat(context.getBean(ServletTraceFilter.class)).isSameAs(custom);
        });
    }

    @Test
    void doesNotRegisterInNonServletApplication() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ServletTraceAutoConfiguration.class))
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ServletTraceFilter.class));
    }

    @Test
    void worksWithoutServletDependencies() {
        new ApplicationContextRunner()
            .withClassLoader(new FilteredClassLoader("jakarta.servlet", "org.springframework.web"))
            .withConfiguration(AutoConfigurations.of(ServletTraceAutoConfiguration.class))
            .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean("servletTraceFilter"));
    }
}
