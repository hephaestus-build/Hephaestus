package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.transaction.support.TransactionTemplate;

class SyncRunsTest extends BaseUnitTest {

    @Test
    void shouldRefuseToStartWithAnInvalidSchedule() {
        assertThatThrownBy(() -> runsWith("0 */6 * * *")).isInstanceOf(IllegalArgumentException.class);
        // Spring's value for a schedule that is off.
        assertThat(runsWith("-").continues(IntegrationKind.OUTLINE)).isTrue();
    }

    private static SyncRuns runsWith(String cron) {
        IntegrationSync<?, ?> runner = mock();
        when(runner.schedule()).thenReturn(cron);
        return new SyncRuns(
                mock(SyncJobService.class),
                mock(SyncRunRepository.class),
                mock(SyncJobRepository.class),
                mock(SyncConnections.class),
                mock(SyncRequests.class),
                mock(TransactionTemplate.class),
                mock(AsyncTaskExecutor.class),
                new SyncSchedules(mock(), Map.of(IntegrationKind.OUTLINE, runner)),
                new SimpleMeterRegistry());
    }
}
