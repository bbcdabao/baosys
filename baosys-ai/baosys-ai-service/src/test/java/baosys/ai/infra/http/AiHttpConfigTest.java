package baosys.ai.infra.http;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class AiHttpConfigTest {

    @Test
    void createsRestClientWithoutExternalBuilderBean() {
        AiHttpConfig config = new AiHttpConfig();
        AiHttpProperties properties = new AiHttpProperties();
        RestClient client = config.aiRestClient(properties);
        assertThat(client).isNotNull();
    }
}
