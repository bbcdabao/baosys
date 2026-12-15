package baosys.ai.infra.template;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JsonPathExtractorTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void extractsNestedObjectsArrayIndexAndWildcardProjections() {
        String json = """
            {
              "code": "SUCCESS",
              "data": {
                "total": 2,
                "items": [
                  {"id": 1, "name": "admin"},
                  {"id": 2, "name": "bao"}
                ]
              }
            }
            """;

        Object data = JsonPathExtractor.extract(mapper, json, "$.data");
        assertThat(data).isInstanceOf(Map.class);
        assertThat(((Map<?, ?>) data).get("total")).isEqualTo(2);

        Object first = JsonPathExtractor.extract(mapper, json, "$.data.items[0].name");
        assertThat(first).isEqualTo("admin");

        Object names = JsonPathExtractor.extract(mapper, json, "$.data.items[*].name");
        assertThat(names).isEqualTo(List.of("admin", "bao"));

        assertThat(JsonPathExtractor.extract(mapper, json, "$.missing.field")).isNull();
    }
}
