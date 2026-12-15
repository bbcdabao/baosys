package baosys.ai.infra.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class OpenAiCompatibleLlmChatClientTest {

    @Test
    void stripsMarkdownJsonCodeFenceCleanly() {
        String fenced = """
            ```json
            {"action":"MATCH_TEMPLATE","templateCode":"MGR_USER_CREATE"}
            ```
            """;
        assertThat(OpenAiCompatibleLlmChatClient.stripJsonFence(fenced))
            .isEqualTo("{\"action\":\"MATCH_TEMPLATE\",\"templateCode\":\"MGR_USER_CREATE\"}");
    }
}
