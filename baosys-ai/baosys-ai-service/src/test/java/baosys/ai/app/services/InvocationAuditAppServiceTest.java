package baosys.ai.app.services;

import static org.assertj.core.api.Assertions.assertThat;

import baosys.ai.api.module.responses.InvocationAuditStatsResponse;
import baosys.ai.infra.persistence.InvocationAuditRepository;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class InvocationAuditAppServiceTest {

    @Test
    void aggregatesSystemStatsAndComputesWeightedLatencyAndSuccessRate() {
        OffsetDateTime now = OffsetDateTime.now();
        InvocationAuditRepository repo = new InvocationAuditRepository(null) {
            @Override
            public List<SystemStatsRow> aggregateBySystemSince(OffsetDateTime since) {
                return List.of(
                    new SystemStatsRow("MGR", 3L, 3L, 100, 180, 300L, 150L, now),
                    new SystemStatsRow("EXT", 1L, 0L, 500, 500, 100L, 50L, now.minusMinutes(5))
                );
            }
        };
        InvocationAuditAppService service = new InvocationAuditAppService(
            repo,
            JsonMapper.builder().build()
        );

        InvocationAuditStatsResponse stats = service.stats(7);
        assertThat(stats.days()).isEqualTo(7);
        assertThat(stats.totalCalls()).isEqualTo(4L);
        assertThat(stats.successCalls()).isEqualTo(3L);
        assertThat(stats.failedCalls()).isEqualTo(1L);
        assertThat(stats.successRate()).isEqualTo(75.0);
        assertThat(stats.avgLatencyMs()).isEqualTo(200);
        assertThat(stats.totalPromptTokens()).isEqualTo(400L);
        assertThat(stats.totalCompletionTokens()).isEqualTo(200L);
        assertThat(stats.systems()).hasSize(2);
        assertThat(stats.systems().get(0).targetSystemCode()).isEqualTo("MGR");
        assertThat(stats.systems().get(0).successRate()).isEqualTo(100.0);
        assertThat(stats.systems().get(1).targetSystemCode()).isEqualTo("EXT");
        assertThat(stats.systems().get(1).failedCalls()).isEqualTo(1L);
    }

    @Test
    void returnsZeroSummaryWhenNoAuditsInWindow() {
        InvocationAuditRepository repo = new InvocationAuditRepository(null) {
            @Override
            public List<SystemStatsRow> aggregateBySystemSince(OffsetDateTime since) {
                return List.of();
            }
        };
        InvocationAuditAppService service = new InvocationAuditAppService(
            repo,
            JsonMapper.builder().build()
        );

        InvocationAuditStatsResponse stats = service.stats(999);
        assertThat(stats.days()).isEqualTo(90);
        assertThat(stats.totalCalls()).isZero();
        assertThat(stats.successRate()).isZero();
        assertThat(stats.avgLatencyMs()).isZero();
        assertThat(stats.systems()).isEmpty();
    }
}
