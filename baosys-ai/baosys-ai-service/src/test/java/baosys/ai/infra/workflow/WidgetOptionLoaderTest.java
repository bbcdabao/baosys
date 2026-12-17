package baosys.ai.infra.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.payloads.CollectionStrategy;
import baosys.ai.api.module.payloads.HttpMethodType;
import baosys.ai.api.module.payloads.ReplyMode;
import baosys.ai.api.module.payloads.RiskLevel;
import baosys.ai.api.module.payloads.SlotValueType;
import baosys.ai.api.module.payloads.SlotWidgetConfig;
import baosys.ai.api.module.payloads.SlotWidgetType;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.WidgetOptionItem;
import baosys.ai.api.module.payloads.WidgetRemoteSourceConfig;
import baosys.ai.api.module.responses.WorkflowWidgetField;
import baosys.ai.infra.persistence.ApiTemplateEntity;
import baosys.ai.infra.persistence.ApiTemplateSlotEntity;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import baosys.ai.infra.template.TargetApiExecutor;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class WidgetOptionLoaderTest {

    private HttpServer mockServer;
    private String baseUrl;
    private JsonMapper mapper;
    private AtomicReference<String> lastAuthHeader;
    private WidgetOptionLoader loader;

    @BeforeEach
    void setUp() throws IOException {
        mapper = JsonMapper.builder().build();
        lastAuthHeader = new AtomicReference<>();

        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/api/baosys-manager/v1/systems", exchange -> {
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] payload = """
                {
                  "code": "SUCCESS",
                  "data": [
                    {
                      "systemType": "MGR",
                      "name": {"zh-CN": "后台管理系统", "en-US": "Manager"},
                      "permissions": [
                        {"code": "MGR:user:list", "name": {"zh-CN": "查看用户"}},
                        {"code": "MGR:user:add", "name": {"zh-CN": "创建用户"}}
                      ]
                    },
                    {
                      "systemType": "AI",
                      "name": {"zh-CN": "AI 智能中台", "en-US": "AI Hub"},
                      "permissions": [
                        {"code": "AI:chat:use", "name": {"zh-CN": "使用 AI 助手"}}
                      ]
                    }
                  ]
                }
                """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        mockServer.start();
        baseUrl = "http://127.0.0.1:" + mockServer.getAddress().getPort();

        TargetServiceRepository svcRepo = new TargetServiceRepository(null) {
            @Override
            public Optional<TargetServiceEntity> findById(long id) {
                return Optional.of(new TargetServiceEntity(
                    1L, "MGR_GW", "Manager Gateway", "MGR", baseUrl,
                    TargetAuthMode.USER_JWT_PASSTHROUGH, 5000, true, 1L,
                    OffsetDateTime.now(), OffsetDateTime.now()
                ));
            }
        };
        TargetApiExecutor executor = new TargetApiExecutor(new InvocationAuditRepository(null), mapper);
        loader = new WidgetOptionLoader(svcRepo, executor, mapper);
    }

    @AfterEach
    void tearDown() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @Test
    void loadsRemotePermissionTreeWithJwtPassthroughAndSupportsFallback() {
        ApiTemplateEntity tpl = sampleTemplate();
        SlotWidgetConfig treeCfg = new SlotWidgetConfig(
            SlotWidgetType.TREE_SELECT,
            "请选择权限",
            null,
            List.of(new WidgetOptionItem("FALLBACK", "兜底项")),
            new WidgetRemoteSourceConfig(
                1L,
                "/api/baosys-manager/v1/systems",
                HttpMethodType.GET,
                "$.data",
                "systemType",
                "name.zh-CN",
                null,
                "permissions",
                "code",
                "name.zh-CN",
                true
            ),
            false,
            true
        );

        ApiTemplateSlotEntity permSlot = new ApiTemplateSlotEntity(
            1L, 1L, "permissions", "权限集合", SlotValueType.STRING_ARRAY,
            true, 40, null, "请勾选权限", "{}", null, false, null,
            mapper.writeValueAsString(treeCfg)
        );

        WorkflowWidgetField field = loader.buildField(tpl, permSlot, null, "jwt-user-token");
        assertThat(field.widgetType()).isEqualTo(SlotWidgetType.TREE_SELECT);
        assertThat(field.includeParentValue()).isTrue();
        assertThat(lastAuthHeader.get()).isEqualTo("Bearer jwt-user-token");
        assertThat(field.options()).hasSize(2);
        assertThat(field.options().get(0).value()).isEqualTo("MGR");
        assertThat(field.options().get(0).label()).isEqualTo("后台管理系统");
        assertThat(field.options().get(0).children()).hasSize(2);
        assertThat(field.options().get(0).children().get(1).value()).isEqualTo("MGR:user:add");

        // 无 token 时不报错，优雅降级为静态兜底选项。
        WorkflowWidgetField fallbackField = loader.buildField(tpl, permSlot, null, null);
        assertThat(fallbackField.options()).hasSize(1);
        assertThat(fallbackField.options().get(0).value()).isEqualTo("FALLBACK");
    }

    @Test
    void infersAutoWidgetTypesForSensitiveEnumAndBooleanSlots() {
        ApiTemplateEntity tpl = sampleTemplate();

        ApiTemplateSlotEntity passSlot = new ApiTemplateSlotEntity(
            1L, 1L, "pass", "初始密码", SlotValueType.PASSWORD,
            true, 10, null, null, "{}", null, true, null, null
        );
        WorkflowWidgetField passField = loader.buildField(tpl, passSlot, "ignored-secret", null);
        assertThat(passField.widgetType()).isEqualTo(SlotWidgetType.PASSWORD);
        assertThat(passField.currentValue()).isNull();

        ApiTemplateSlotEntity enumSlot = new ApiTemplateSlotEntity(
            2L, 1L, "sys", "子系统", SlotValueType.ENUM,
            true, 20, null, null, "{\"enumOptions\":[\"MGR\",\"AI\"]}", null, false, null, null
        );
        WorkflowWidgetField enumField = loader.buildField(tpl, enumSlot, "MGR", null);
        assertThat(enumField.widgetType()).isEqualTo(SlotWidgetType.RADIO);
        assertThat(enumField.options()).hasSize(2);

        ApiTemplateSlotEntity boolSlot = new ApiTemplateSlotEntity(
            3L, 1L, "enabled", "是否启用", SlotValueType.BOOLEAN,
            false, 30, null, null, "{}", "true", false, null, null
        );
        WorkflowWidgetField boolField = loader.buildField(tpl, boolSlot, null, null);
        assertThat(boolField.widgetType()).isEqualTo(SlotWidgetType.SWITCH);
    }

    private static ApiTemplateEntity sampleTemplate() {
        return new ApiTemplateEntity(
            1L, "TPL", "测试模板", "MGR", 1L, "测试", "[]", null,
            HttpMethodType.POST, "/api/test", "{}", "{}", null,
            TargetAuthMode.USER_JWT_PASSTHROUGH, CollectionStrategy.ONE_BY_ONE, RiskLevel.WRITE,
            false, null, "[]", "$.data", ReplyMode.LLM_SUMMARY, null, null,
            null, null, 1, true, 1L, OffsetDateTime.now(), OffsetDateTime.now(), "[]"
        );
    }
}
