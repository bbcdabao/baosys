package baosys.manager.app.config;

import static org.assertj.core.api.Assertions.*;

import baosys.manager.api.module.responses.SystemDefinition;
import baosys.manager.api.module.responses.SystemDefinition.PermissionDefinition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SystemCatalogTest {

    private static final Map<String, String> NAMES = Map.of("zh-CN", "测试", "en-US", "Test");

    @Test
    void loadsManagerFixtureWithLocalizedNames() {
        var catalog = CatalogFixture.load();
        assertThat(catalog.systems().get(0).name()).containsEntry("zh-CN", "后台管理");
        assertThat(catalog.codes("MGR")).contains("MGR:user:add", "MGR:user:session:kick");
        assertThat(catalog.contains("UNKNOWN")).isFalse();
    }

    @Test
    void rejectsDuplicateTypesAndEmptyCatalog() {
        var manager = system("MGR", List.of());
        assertThatThrownBy(() -> new SystemCatalog(List.of(manager, manager)))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Duplicate system-type")
            .hasMessageContaining("baosys.systems[1].system-type");
        assertThatThrownBy(() -> new SystemCatalog(List.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("must not be empty");
    }

    @Test
    void rejectsInvalidCodesAndMissingTranslations() {
        for (String badSystem : List.of("", " ", "mgr", "2CRM", "_CRM", "CRM-2", "CRM,2", "CRM:2")) {
            assertThatThrownBy(() ->
                new SystemCatalog(List.of(system("MGR", List.of()), system(badSystem, List.of())))
            )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("baosys.systems[1].system-type");
        }
        for (String code : List.of(
            "",
            " ",
            "MGR",
            "customOperation",
            "CRM2:order:list",
            "MGR:",
            "MGR::list",
            "MGR:user:",
            "MGR:user,admin:list",
            "MGR:user list",
            " MGR:user:list"
        )) {
            assertThatThrownBy(() ->
                new SystemCatalog(
                    List.of(system("MGR", List.of(new PermissionDefinition(code, NAMES))))
                )
            )
                .as("code=%s", code)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("system MGR")
                .hasMessageContaining("permissions[0].code");
        }
        var permission = new PermissionDefinition("MGR:shared:read", NAMES);
        assertThatThrownBy(() ->
            new SystemCatalog(List.of(system("MGR", List.of(permission, permission))))
        )
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Duplicate permission")
            .hasMessageContaining("permissions[1].code");
        assertThatThrownBy(() ->
            new SystemCatalog(
                List.of(new SystemDefinition("MGR", Map.of("zh-CN", "管理"), List.of(), "http://localhost:8080/", "/users-management"))
            )
        )
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("en-US")
            .hasMessageContaining("system MGR");
    }

    private static SystemDefinition system(String type, List<PermissionDefinition> permissions) {
        return new SystemDefinition(type, NAMES, permissions, "http://localhost:8080/", "/users-management");
    }

    @Test
    void acceptsAlphanumericUnderscoreSystemsAndMultiSegmentPermissions() {
        var catalog = new SystemCatalog(
            List.of(
                system(
                    "MGR",
                    List.of(
                        new PermissionDefinition("MGR:user:list", NAMES),
                        new PermissionDefinition("MGR:user:session:list", NAMES)
                    )
                ),
                system(
                    "CRM2",
                    List.of(
                        new PermissionDefinition("CRM2:customer:list", NAMES),
                        new PermissionDefinition("CRM2:order:item:export", NAMES)
                    )
                ),
                system("ERP_V2", List.of(new PermissionDefinition("ERP_V2:read", NAMES)))
            )
        );
        var grants = java.util.Set.of(
            "MGR",
            "MGR:user:session:list",
            "CRM2",
            "CRM2:customer:list",
            "CRM2:order:item:export",
            "ERP_V2",
            "ERP_V2:read"
        );
        assertThat(catalog.validateGrants(grants)).isEqualTo(grants);
        assertThat(catalog.effectiveGrants(grants)).isEqualTo(grants);
        assertThatThrownBy(() ->
            baosys.manager.infra.database.converter.PermissionPersistenceConverter.encode(
                java.util.Set.of("MGR:a,b")
            )
        ).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesManagerEntryAndRejectsOrphanApiGrants() {
        var catalog = CatalogFixture.load();
        var grants = java.util.Set.of("MGR", "MGR:user:list");
        assertThat(catalog.validateGrants(grants)).isEqualTo(grants);
        assertThat(catalog.validateGrants(java.util.Set.of("MGR"))).containsExactly("MGR");
        assertThat(catalog.validateGrants(java.util.Set.of())).isEmpty();
        assertThatThrownBy(() ->
            catalog.validateGrants(java.util.Set.of("MGR:user:list"))
        ).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.validateGrants(java.util.Set.of("UNKNOWN"))).isInstanceOf(
            IllegalArgumentException.class
        );
        assertThat(
            catalog.effectiveGrants(
                java.util.Set.of("MGR", "MGR:user:list", "retired:code", "REMOVED")
            )
        ).containsExactlyInAnyOrder("MGR", "MGR:user:list");
    }
}
