package baosys.ai.infra.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.TemplateSlotPayload;
import baosys.ai.api.module.payloads.WorkflowStepPayload;
import baosys.ai.app.error.AiBusinessException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SafeTemplateRendererTest {

    private SafeTemplateRenderer renderer;

    @BeforeEach
    void setUp() {
        renderer = new SafeTemplateRenderer(JsonMapper.builder().build());
    }

    @Test
    void validatesPathSafetyUndefinedSlotsAndAuthorizationHeader() {
        assertThatThrownBy(() -> renderer.validateTemplateDefinition(
            "/api/../secret",
            Map.of(),
            Map.of(),
            null,
            List.of(),
            List.of()
        )).isInstanceOf(AiBusinessException.class).extracting("code").isEqualTo("AI_400_105");

        assertThatThrownBy(() -> renderer.validateTemplateDefinition(
            "/api/users/{{missingSlot}}",
            Map.of(),
            Map.of(),
            null,
            List.of(),
            List.of()
        )).isInstanceOf(AiBusinessException.class).extracting("code").isEqualTo("AI_400_102");

        assertThatThrownBy(() -> renderer.validateTemplateDefinition(
            "/api/users",
            Map.of(),
            Map.of("Authorization", "Bearer hacked"),
            null,
            List.of(),
            List.of()
        )).isInstanceOf(AiBusinessException.class).extracting("code").isEqualTo("AI_400_106");

        renderer.validateTemplateDefinition(
            "/api/users/{{id}}",
            Map.of("name", "{{name}}"),
            Map.of("X-Custom", "1"),
            "{\"name\":\"{{name}}\"}",
            List.of(
                new TemplateSlotPayload("id", "ID", SlotValueType.INTEGER, true, 10, null, null, null, null, false, null),
                new TemplateSlotPayload("name", "名称", SlotValueType.STRING, false, 20, null, null, null, null, false, null)
            ),
            List.of()
        );
    }

    @Test
    void rendersTypedJsonMasksSensitivePasswordAndPreventsJsonInjection() {
        List<SafeTemplateRenderer.SlotSpec> slots = List.of(
            new SafeTemplateRenderer.SlotSpec(
                "name", "账户名", SlotValueType.STRING, true, Map.of("maxLength", 32), null, false
            ),
            new SafeTemplateRenderer.SlotSpec(
                "pass", "密码", SlotValueType.PASSWORD, true, Map.of("minLength", 8), null, true
            ),
            new SafeTemplateRenderer.SlotSpec(
                "permissions", "权限", SlotValueType.STRING_ARRAY, true, Map.of(), null, false
            ),
            new SafeTemplateRenderer.SlotSpec(
                "enabled", "启用", SlotValueType.BOOLEAN, false, Map.of(), true, false
            )
        );

        String bodyTpl = """
            {"name":"{{name}}","pass":"{{pass}}","permissions":{{permissions}},"enabled":{{enabled}}}
            """;

        RenderedHttpRequest rendered = renderer.render(
            HttpMethodType.POST,
            "http://127.0.0.1:8080/",
            "/api/baosys-manager/v1/users",
            Map.of(),
            Map.of(),
            bodyTpl,
            slots,
            Map.of(
                "name", "alice\"injected",
                "pass", "SuperSecret123!",
                "permissions", "AI, AI:chat:use"
            )
        );

        assertThat(rendered.isReadyToExecute()).isTrue();
        assertThat(rendered.resolvedUrl()).isEqualTo("http://127.0.0.1:8080/api/baosys-manager/v1/users");
        assertThat(rendered.body()).contains("\"name\":\"alice\\\"injected\"");
        assertThat(rendered.body()).contains("\"pass\":\"SuperSecret123!\"");
        assertThat(rendered.body()).contains("\"permissions\":[\"AI\",\"AI:chat:use\"]");
        assertThat(rendered.body()).contains("\"enabled\":true");

        // 脱敏体和脱敏槽位均绝不含明文密码。
        assertThat(rendered.maskedBody()).contains("\"pass\":\"******\"").doesNotContain("SuperSecret123!");
        assertThat(rendered.maskedSlotValues().get("pass")).isEqualTo("******");
    }

    @Test
    void reportsMissingRequiredAndValidationErrorsAndBlocksPathTraversal() {
        List<SafeTemplateRenderer.SlotSpec> slots = List.of(
            new SafeTemplateRenderer.SlotSpec(
                "userId", "用户ID", SlotValueType.STRING, true, Map.of(), null, false
            ),
            new SafeTemplateRenderer.SlotSpec(
                "pass", "密码", SlotValueType.PASSWORD, true, Map.of("minLength", 8), null, true
            )
        );

        RenderedHttpRequest rendered = renderer.render(
            HttpMethodType.DELETE,
            "http://127.0.0.1:8080",
            "/api/users/{{userId}}",
            Map.of(),
            Map.of(),
            null,
            slots,
            Map.of("userId", "../admin", "pass", "123")
        );

        assertThat(rendered.isReadyToExecute()).isFalse();
        assertThat(rendered.validationErrors()).containsKeys("userId", "pass");
    }

    @Test
    void validatesMultiStepOutputVariableChainingAndRejectsUnknownStepVariables() {
        List<TemplateSlotPayload> slots = List.of(
            new TemplateSlotPayload("name", "账户名", SlotValueType.STRING, true, 10, null, null, null, null, false, null)
        );
        List<WorkflowStepPayload> validSteps = List.of(
            new WorkflowStepPayload(
                "step1", "创建", null, HttpMethodType.POST, "/api/users",
                Map.of(), Map.of(), "{\"name\":\"{{name}}\"}",
                null, "$.data", Map.of("createdUserId", "$.id"), null, null, false
            ),
            new WorkflowStepPayload(
                "step2", "核验", null, HttpMethodType.GET, "/api/users/{{createdUserId}}",
                Map.of(), Map.of(), null,
                null, "$.data", Map.of(), null, null, false
            )
        );
        renderer.validateWorkflowDefinition("/api/users", Map.of(), Map.of(), null, slots, List.of(), validSteps);

        // 下游引用了未定义的变量应报错。
        List<WorkflowStepPayload> invalidSteps = List.of(
            new WorkflowStepPayload(
                "step1", "核验", null, HttpMethodType.GET, "/api/users/{{unknownVar}}",
                Map.of(), Map.of(), null,
                null, "$.data", Map.of(), null, null, false
            )
        );
        assertThatThrownBy(() -> renderer.validateWorkflowDefinition(
            "/api/users", Map.of(), Map.of(), null, slots, List.of(), invalidSteps
        )).isInstanceOf(AiBusinessException.class).extracting("code").isEqualTo("AI_400_102");
    }
}
