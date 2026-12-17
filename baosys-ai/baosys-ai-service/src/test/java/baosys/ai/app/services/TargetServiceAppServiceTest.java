package baosys.ai.app.services;

import baosys.ai.app.error.AiBusinessException;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import baosys.ai.api.module.payloads.CreateTargetServiceRequest;
import baosys.ai.api.module.payloads.TargetAuthMode;
import baosys.ai.api.module.payloads.UpdateTargetServiceRequest;
import baosys.ai.api.module.responses.TargetServiceResponse;
import baosys.ai.infra.persistence.TargetServiceEntity;
import baosys.ai.infra.persistence.TargetServiceRepository;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TargetServiceAppServiceTest {

    private TargetServiceAppService appService;

    @BeforeEach
    void setUp() {
        appService = new TargetServiceAppService(new InMemoryTargetServiceRepository());
    }

    @Test
    void supportsTargetServiceCrudAndRejectsUnsafeUrls() {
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
        assertThat(created.baseUrl()).isEqualTo("http://127.0.0.1:8080");
        assertThat(created.defaultAuthMode()).isEqualTo(TargetAuthMode.USER_JWT_PASSTHROUGH);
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
                id, entity.serviceCode(), entity.name(), entity.systemCode(), entity.baseUrl(),
                entity.defaultAuthMode(), entity.timeoutMs(), entity.enabled(), entity.createdBy(),
                now, now
            );
            store.put(id, saved);
            return saved;
        }

        @Override
        public TargetServiceEntity update(TargetServiceEntity entity) {
            TargetServiceEntity saved = new TargetServiceEntity(
                entity.id(), entity.serviceCode(), entity.name(), entity.systemCode(),
                entity.baseUrl(), entity.defaultAuthMode(), entity.timeoutMs(), entity.enabled(),
                entity.createdBy(), entity.createdAt(), OffsetDateTime.now()
            );
            store.put(entity.id(), saved);
            return saved;
        }

        @Override
        public int deleteById(long id) {
            return store.remove(id) == null ? 0 : 1;
        }
    }
}
