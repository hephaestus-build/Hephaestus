package de.tum.cit.aet.hephaestus.work.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.integrations.IntegrationSync;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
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

    @Test
    void aJobCannotMoveToAnotherTeamOrAReconnectedAccount() {
        var connections = mock(SyncConnections.class);
        var source =
                new SyncConnections.Source(7, 13, IntegrationKind.OUTLINE, ConnectionState.ACTIVE, "team", 4, null);
        var replacement =
                new SyncConnections.Source(7, 13, IntegrationKind.OUTLINE, ConnectionState.ACTIVE, "other", 4, null);
        when(connections.findForSync(7, 13))
                .thenReturn(Optional.of(replacement))
                .thenReturn(Optional.of(source));
        var passes = new ArrayList<SyncRun.Pass>();
        IntegrationSync<Void, Void> reader = run -> passes.add(run.pass());
        var schedules = SyncTestSchedules.of(connections, Map.of(source.kind(), reader));
        SyncExecutionHandle handle = mock();
        assertThatThrownBy(() -> schedules.start(reader, source.toRef(), 4, SyncRun.Pass.FULL, handle))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> schedules.start(reader, source.toRef(), 3, SyncRun.Pass.FULL, handle))
                .isInstanceOf(SecurityException.class);
        schedules.start(reader, source.toRef(), 4, SyncRun.Pass.WAITING, handle);
        assertThat(passes).containsExactly(SyncRun.Pass.WAITING);
    }

    @Test
    void cancellationStopsBeforeOpeningAClient() {
        var connections = mock(SyncConnections.class);
        var source =
                new SyncConnections.Source(7, 13, IntegrationKind.OUTLINE, ConnectionState.ACTIVE, "team", 4, null);
        IntegrationSync<Void, Void> reader = mock();
        var schedules = SyncTestSchedules.of(connections, Map.of(source.kind(), reader));
        SyncExecutionHandle handle = mock();
        when(handle.stopsHere()).thenReturn(true);
        schedules.start(reader, source.toRef(), 4, SyncRun.Pass.FULL, handle);
        verifyNoInteractions(reader, connections);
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
