package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.TargetResponseProtocol;
import baosys.ai.api.module.payloads.TargetRouteMode;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.api.module.responses.TargetServiceTestResponse;
import baosys.ai.app.error.AiBusinessException;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TargetServiceAppServiceTest {

    private InMemoryTargetServiceRepository repository;
    private TargetServiceAppService appService;

    @BeforeEach
    void setUp() {
        repository = new InMemoryTargetServiceRepository();
        appService = new TargetServiceAppService(repository);
    }

    @Test
    void supportsStaticUrlCrudAndRejectsDuplicates() {
        TargetServiceResponse created = appService.create(
            202L,
            new CreateTargetServiceRequest(
                "MGR_GATEWAY",
                "BaoSys Manager 网关",
                "MGR",
                "http://127.0.0.1:8080/",
                null,
                null,
                null
            )
        );
        assertThat(created.routeMode()).isEqualTo(TargetRouteMode.STATIC_URL);
        assertThat(created.baseUrl()).isEqualTo("http://127.0.0.1:8080");
        assertThat(created.displayEndpoint()).isEqualTo("http://127.0.0.1:8080");
        assertThat(created.defaultAuthMode()).isEqualTo(TargetAuthMode.USER_JWT_PASSTHROUGH);
        assertThat(created.responseProtocol()).isEqualTo(TargetResponseProtocol.BAOSYS_STANDARD);
        assertThat(created.timeoutMs()).isEqualTo(10_000);
        assertThat(created.enabled()).isTrue();
        assertThat(created.createdBy()).isEqualTo(202L);

        TargetServiceResponse updated = appService.update(
            created.id(),
            new UpdateTargetServiceRequest(
                "Manager Gateway Updated",
                "MGR",
                "https://app.baosys.local",
                TargetAuthMode.USER_JWT_PASSTHROUGH,
                15_000,
                true
            )
        );
        assertThat(updated.baseUrl()).isEqualTo("https://app.baosys.local");
        assertThat(updated.timeoutMs()).isEqualTo(15_000);

        TargetServiceResponse disabled = appService.setEnabled(created.id(), false);
        assertThat(disabled.enabled()).isFalse();

        assertThatThrownBy(() -> appService.create(
            202L,
            new CreateTargetServiceRequest(
                "MGR_GATEWAY",
                "Dup",
                "MGR",
                "http://127.0.0.1:8080",
                null,
                null,
                true
            )
        ))
            .isInstanceOf(AiBusinessException.class)
            .extracting("code")
            .isEqualTo("AI_409_002");

        appService.delete(created.id());
        assertThat(appService.list(null, null, null, 0, 20).total()).isZero();
    }

    @Test
    void supportsServiceDiscoveryStaticHeadersEncryptionAndCustomSuccessCodes() throws IOException {
        AtomicReference<String> probeAuthHeader = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/healthz", exchange -> {
            probeAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] ok = "{\"status\":\"UP\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, ok.length);
            exchange.getResponseBody().write(ok);
            exchange.close();
        });
        server.start();
        String stubUrl = "http://127.0.0.1:" + server.getAddress().getPort();

        try {
            // 1. 服务发现模式创建 + 逻辑展示地址。
            TargetServiceResponse discovery = appService.create(
                301L,
                new CreateTargetServiceRequest(
                    "MGR_DISCOVERY",
                    "Manager 服务发现",
                    "MGR",
                    TargetRouteMode.SERVICE_DISCOVERY,
                    null,
                    "baosys-manager",
                    "http",
                    "/baosys-manager/",
                    TargetAuthMode.USER_JWT_PASSTHROUGH,
                    null,
                    TargetResponseProtocol.BAOSYS_STANDARD,
                    null,
                    List.of("/v1/"),
                    "/actuator/health",
                    "内网注册中心直连",
                    8000,
                    true
                )
            );
            assertThat(discovery.routeMode()).isEqualTo(TargetRouteMode.SERVICE_DISCOVERY);
            assertThat(discovery.baseUrl()).isNull();
            assertThat(discovery.discoveryServiceId()).isEqualTo("baosys-manager");
            assertThat(discovery.contextPath()).isEqualTo("/baosys-manager");
            assertThat(discovery.displayEndpoint()).isEqualTo("lb://baosys-manager/baosys-manager");
            assertThat(discovery.allowedPathPrefixes()).containsExactly("/v1");

            // 未配置注册中心时探活优雅返回不可达并给出明确提示。
            TargetServiceTestResponse noDiscoveryProbe = appService.testConnectivity(discovery.id());
            assertThat(noDiscoveryProbe.reachable()).isFalse();
            assertThat(noDiscoveryProbe.message()).contains("未启用微服务发现组件");

            // 2. 外部系统加密静态头 + 自定义成功码 + 探活注入静态头。
            TargetServiceResponse external = appService.create(
                301L,
                new CreateTargetServiceRequest(
                    "EXT_ERP",
                    "外部 ERP API",
                    "ERP",
                    TargetRouteMode.STATIC_URL,
                    stubUrl,
                    null,
                    null,
                    null,
                    TargetAuthMode.STATIC_HEADER,
                    Map.of("Authorization", "Bearer erp-secret-99887766", "X-Api-Key", "ak_12345678"),
                    TargetResponseProtocol.CUSTOM_SUCCESS_CODE,
                    " 0 , 200 , OK ",
                    List.of("/api/v1"),
                    "/healthz",
                    "外部合作方 ERP",
                    5000,
                    true
                )
            );
            assertThat(external.hasStaticHeaders()).isTrue();
            assertThat(external.staticHeadersMask().get("Authorization")).isEqualTo("Bearer erp-****7766");
            assertThat(external.staticHeadersMask().get("X-Api-Key")).isEqualTo("ak_1****5678");
            assertThat(external.successCodes()).isEqualTo("0,200,OK");

            TargetServiceEntity stored = repository.findById(external.id()).orElseThrow();
            assertThat(stored.staticHeadersCiphertext())
                .startsWith("v1:")
                .doesNotContain("erp-secret-99887766");

            // 探活验证确实携带了服务级解密后的静态头。
            TargetServiceTestResponse probe = appService.testConnectivity(external.id());
            assertThat(probe.reachable()).isTrue();
            assertThat(probe.httpStatus()).isEqualTo(200);
            assertThat(probeAuthHeader.get()).isEqualTo("Bearer erp-secret-99887766");

            // 更新留空 staticHeaders 时保留原有加密头。
            TargetServiceResponse kept = appService.update(
                external.id(),
                new UpdateTargetServiceRequest(
                    "外部 ERP API v2",
                    "ERP",
                    TargetRouteMode.STATIC_URL,
                    stubUrl,
                    null,
                    null,
                    null,
                    TargetAuthMode.STATIC_HEADER,
                    null,
                    false,
                    TargetResponseProtocol.HTTP_STATUS_ONLY,
                    null,
                    null,
                    null,
                    null,
                    6000,
                    true
                )
            );
            assertThat(kept.hasStaticHeaders()).isTrue();
            assertThat(kept.staticHeadersMask().get("Authorization")).isEqualTo("Bearer erp-****7766");
            assertThat(kept.responseProtocol()).isEqualTo(TargetResponseProtocol.HTTP_STATUS_ONLY);
            assertThat(kept.successCodes()).isNull();

            // clearStaticHeaders=true 清空加密头。
            TargetServiceResponse cleared = appService.update(
                external.id(),
                new UpdateTargetServiceRequest(
                    "外部 ERP API v2",
                    "ERP",
                    TargetRouteMode.STATIC_URL,
                    stubUrl,
                    null,
                    null,
                    null,
                    TargetAuthMode.NONE,
                    null,
                    true,
                    TargetResponseProtocol.HTTP_STATUS_ONLY,
                    null,
                    null,
                    null,
                    null,
                    6000,
                    true
                )
            );
            assertThat(cleared.hasStaticHeaders()).isFalse();
            assertThat(cleared.staticHeadersMask()).isEmpty();

            // 自定义成功码未填成功码时拒绝保存。
            assertThatThrownBy(() -> appService.create(
                301L,
                new CreateTargetServiceRequest(
                    "BAD_CUSTOM_CODE",
                    "缺成功码",
                    "ERP",
                    TargetRouteMode.STATIC_URL,
                    stubUrl,
                    null,
                    null,
                    null,
                    TargetAuthMode.NONE,
                    null,
                    TargetResponseProtocol.CUSTOM_SUCCESS_CODE,
                    "   ",
                    null,
                    null,
                    null,
                    5000,
                    true
                )
            ))
                .isInstanceOf(AiBusinessException.class)
                .extracting("code")
                .isEqualTo("AI_400_117");
        } finally {
            server.stop(0);
        }
    }

    private static final class InMemoryTargetServiceRepository extends TargetServiceRepository {

        private final AtomicLong seq = new AtomicLong(1L);
        private final Map<Long, TargetServiceEntity> store = new LinkedHashMap<>();

        InMemoryTargetServiceRepository() {
            super(null);
        }

        @Override
        public List<TargetServiceEntity> findPage(
            String systemCode,
            String keyword,
            Boolean enabled,
            int offset,
            int limit
        ) {
            return store.values().stream().skip(offset).limit(limit).toList();
        }

        @Override
        public long count(String systemCode, String keyword, Boolean enabled) {
            return store.size();
        }

        @Override
        public Optional<TargetServiceEntity> findById(long id) {
            return Optional.ofNullable(store.get(id));
        }

        @Override
        public boolean existsByServiceCode(String serviceCode) {
            return store.values().stream().anyMatch(e -> e.serviceCode().equals(serviceCode));
        }

        @Override
        public TargetServiceEntity insert(TargetServiceEntity entity) {
            long id = seq.getAndIncrement();
            OffsetDateTime now = OffsetDateTime.now();
            TargetServiceEntity saved = new TargetServiceEntity(
                id,
                entity.serviceCode(),
                entity.name(),
                entity.systemCode(),
                entity.routeMode(),
                entity.baseUrl(),
                entity.discoveryServiceId(),
                entity.discoveryScheme(),
                entity.contextPath(),
                entity.defaultAuthMode(),
                entity.staticHeadersCiphertext(),
                entity.staticHeadersMaskJson(),
                entity.responseProtocol(),
                entity.successCodes(),
                entity.allowedPathPrefixesJson(),
                entity.healthCheckPath(),
                entity.description(),
                entity.timeoutMs(),
                entity.enabled(),
                entity.createdBy(),
                now,
                now
            );
            store.put(id, saved);
            return saved;
        }

        @Override
        public TargetServiceEntity update(TargetServiceEntity entity) {
            TargetServiceEntity saved = new TargetServiceEntity(
                entity.id(),
                entity.serviceCode(),
                entity.name(),
                entity.systemCode(),
                entity.routeMode(),
                entity.baseUrl(),
                entity.discoveryServiceId(),
                entity.discoveryScheme(),
                entity.contextPath(),
                entity.defaultAuthMode(),
                entity.staticHeadersCiphertext(),
                entity.staticHeadersMaskJson(),
                entity.responseProtocol(),
                entity.successCodes(),
                entity.allowedPathPrefixesJson(),
                entity.healthCheckPath(),
                entity.description(),
                entity.timeoutMs(),
                entity.enabled(),
                entity.createdBy(),
                entity.createdAt(),
                OffsetDateTime.now()
            );
            store.put(entity.id(), saved);
            return saved;
        }

        @Override
        public Optional<TargetServiceEntity> updateEnabled(long id, boolean enabled) {
            TargetServiceEntity existing = store.get(id);
            if (existing == null) {
                return Optional.empty();
            }
            TargetServiceEntity updated = new TargetServiceEntity(
                existing.id(),
                existing.serviceCode(),
                existing.name(),
                existing.systemCode(),
                existing.routeMode(),
                existing.baseUrl(),
                existing.discoveryServiceId(),
                existing.discoveryScheme(),
                existing.contextPath(),
                existing.defaultAuthMode(),
                existing.staticHeadersCiphertext(),
                existing.staticHeadersMaskJson(),
                existing.responseProtocol(),
                existing.successCodes(),
                existing.allowedPathPrefixesJson(),
                existing.healthCheckPath(),
                existing.description(),
                existing.timeoutMs(),
                enabled,
                existing.createdBy(),
                existing.createdAt(),
                OffsetDateTime.now()
            );
            store.put(id, updated);
            return Optional.of(updated);
        }

        @Override
        public int deleteById(long id) {
            return store.remove(id) == null ? 0 : 1;
        }
    }
}
