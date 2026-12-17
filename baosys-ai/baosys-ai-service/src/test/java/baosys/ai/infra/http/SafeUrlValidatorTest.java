package baosys.ai.infra.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.ModelProtocol;
import baosys.ai.app.error.AiBusinessException;
import org.junit.jupiter.api.Test;

class SafeUrlValidatorTest {

    @Test
    void normalizesValidHttpAndBrowserUrls() {
        assertThat(SafeUrlValidator.normalizeHttpBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1///", "基址"))
            .isEqualTo("https://dashscope.aliyuncs.com/compatible-mode/v1");
        assertThat(SafeUrlValidator.normalizeHttpBaseUrl("http://127.0.0.1:8080/", "基址"))
            .isEqualTo("http://127.0.0.1:8080");
        assertThat(SafeUrlValidator.normalizeModelBaseUrl("", ModelProtocol.BROWSER_WEB_SPEECH))
            .isEqualTo(SafeUrlValidator.BROWSER_NATIVE_URI);
    }

    @Test
    void rejectsUnsafeProtocolsCredentialsAndQueries() {
        assertThatThrownBy(() -> SafeUrlValidator.normalizeHttpBaseUrl("file:///etc/passwd", "基址"))
            .isInstanceOf(AiBusinessException.class);
        assertThatThrownBy(() -> SafeUrlValidator.normalizeHttpBaseUrl("http://user:pass@127.0.0.1:8080", "基址"))
            .isInstanceOf(AiBusinessException.class);
        assertThatThrownBy(() -> SafeUrlValidator.normalizeHttpBaseUrl("https://example.com/v1?x=1", "基址"))
            .isInstanceOf(AiBusinessException.class);
        assertThatThrownBy(() -> SafeUrlValidator.normalizeHttpBaseUrl("https://example.com/v1#frag", "基址"))
            .isInstanceOf(AiBusinessException.class);
    }
}
