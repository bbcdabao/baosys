package baosys.ai.infra.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.WorkflowExposureMode;
import baosys.ai.api.module.responses.WorkflowValidationResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorkflowDslValidatorTest {

    private final WorkflowDslValidator validator = new WorkflowDslValidator();

    @Test
    void validStatelessWorkflowResolvesToToolMode() {
        Map<String, Object> dsl = Map.of(
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_kb", "type", "knowledge_retrieval", "config", Map.of("topK", 3)),
                Map.of("id", "n_llm", "type", "llm", "config", Map.of("prompt", "hello {{n_start.userQuery}}")),
                Map.of("id", "n_end", "type", "end", "config", Map.of("replyTemplate", "{{n_llm.text}}"))
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_kb"),
                Map.of("id", "e2", "source", "n_kb", "target", "n_llm"),
                Map.of("id", "e3", "source", "n_llm", "target", "n_end")
            )
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.AUTO);

        assertThat(res.valid()).isTrue();
        assertThat(res.effectiveExposureMode()).isEqualTo("TOOL");
        assertThat(res.nodeCount()).isEqualTo(4);
        assertThat(res.edgeCount()).isEqualTo(3);
        assertThat(res.errors()).isEmpty();
    }

    @Test
    void workflowWithHumanInputForcesSubgraphMode() {
        Map<String, Object> dsl = Map.of(
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_pwd", "type", "human_input", "config", Map.of("widgetType", "PASSWORD")),
                Map.of("id", "n_end", "type", "end", "config", Map.of())
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_pwd"),
                Map.of("id", "e2", "source", "n_pwd", "target", "n_end")
            )
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.TOOL);

        assertThat(res.valid()).isTrue();
        assertThat(res.effectiveExposureMode()).isEqualTo("SUBGRAPH");
        assertThat(res.warnings()).anyMatch(w -> w.contains("SUBGRAPH"));
    }

    @Test
    void rejectsDangerousExpressionUnsupportedTypeAndSelfLoop() {
        Map<String, Object> dsl = Map.of(
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_bad", "type", "shell_exec", "config", Map.of()),
                Map.of("id", "n_http", "type", "http_api", "config", Map.of()),
                Map.of("id", "n_end", "type", "end", "config", Map.of())
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_start"),
                Map.of(
                    "id", "e2",
                    "source", "n_start",
                    "target", "n_end",
                    "condition", "__import__('os').system('id')"
                )
            )
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.AUTO);

        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).anyMatch(e -> e.contains("类型不支持"));
        assertThat(res.errors()).anyMatch(e -> e.contains("自环"));
        assertThat(res.errors()).anyMatch(e -> e.contains("禁止的脚本关键字"));
        assertThat(res.errors()).anyMatch(e -> e.contains("targetServiceCode"));
    }

    @Test
    void rejectsDisconnectedEndNode() {
        Map<String, Object> dsl = Map.of(
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_end", "type", "end", "config", Map.of())
            ),
            "edges", List.of()
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.AUTO);

        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).anyMatch(e -> e.contains("无法到达任何 end"));
    }

    @Test
    void validatesGuardrailSettingsAndWarnsOnDirectedCycle() {
        Map<String, Object> dsl = Map.of(
            "settings", Map.of("recursionLimit", 500, "timeoutSeconds", 1),
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_a", "type", "condition", "config", Map.of()),
                Map.of("id", "n_b", "type", "condition", "config", Map.of()),
                Map.of("id", "n_end", "type", "end", "config", Map.of())
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_a"),
                Map.of("id", "e2", "source", "n_a", "target", "n_b"),
                Map.of("id", "e3", "source", "n_b", "target", "n_a"),
                Map.of("id", "e4", "source", "n_b", "target", "n_end")
            )
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.AUTO);

        assertThat(res.valid()).isFalse();
        assertThat(res.errors()).anyMatch(e -> e.contains("recursionLimit"));
        assertThat(res.errors()).anyMatch(e -> e.contains("timeoutSeconds"));
        assertThat(res.warnings()).anyMatch(w -> w.contains("有向循环"));
    }

    @Test
    void acceptsHttpApiNodeBoundToApiTemplateIdWithoutCustomPath() {
        Map<String, Object> dsl = Map.of(
            "nodes", List.of(
                Map.of("id", "n_start", "type", "start", "config", Map.of()),
                Map.of("id", "n_api", "type", "http_api", "config", Map.of("apiTemplateId", 77)),
                Map.of("id", "n_end", "type", "end", "config", Map.of("replyTemplate", "OK"))
            ),
            "edges", List.of(
                Map.of("id", "e1", "source", "n_start", "target", "n_api"),
                Map.of("id", "e2", "source", "n_api", "target", "n_end")
            )
        );

        WorkflowValidationResponse res = validator.validate(dsl, WorkflowExposureMode.AUTO);

        assertThat(res.valid()).isTrue();
        assertThat(res.effectiveExposureMode()).isEqualTo("TOOL");
        assertThat(res.errors()).isEmpty();
    }
}
