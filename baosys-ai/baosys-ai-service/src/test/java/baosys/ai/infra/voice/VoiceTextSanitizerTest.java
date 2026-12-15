package baosys.ai.infra.voice;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class VoiceTextSanitizerTest {

    @Test
    void sanitizesMarkdownCodeBlocksAndSplitsIntoSpokenSentences() {
        String raw = """
            **账户创建成功**！
            ```json
            {"id": 100}
            ```
            密码 ****** 已隐藏。请问还需要什么帮助？
            """;
        String cleaned = VoiceTextSanitizer.sanitizeForSpeech(raw);
        assertThat(cleaned).doesNotContain("```").doesNotContain("**").doesNotContain("******");
        assertThat(cleaned).contains("已隐藏");

        List<String> sentences = VoiceTextSanitizer.splitSentences(cleaned, 120);
        assertThat(sentences).hasSizeGreaterThanOrEqualTo(3);
    }
}
