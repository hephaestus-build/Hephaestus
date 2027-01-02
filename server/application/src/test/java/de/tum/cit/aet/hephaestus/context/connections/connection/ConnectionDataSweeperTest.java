package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.AwaitingErasure;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.PrivacyJobMetrics;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** What each pass reports to the privacy-job alert. */
class ConnectionDataSweeperTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    @Mock
    private Workspaces workspaces;

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ConnectionErasures erasures;

    @Mock
    private CleanupRuns.Cleanup cleanup;

    @Test
    void shouldReportAFailureAndEraseTheRestWhenOneErasureFails() {
        when(workspaces.idsOfOrganization()).thenReturn(List.of(1L, 2L, 3L));
        for (long workspace : List.of(1L, 2L, 3L)) {
            when(connections.findDueErasures(workspace, NOW)).thenAnswer(call -> {
                assertThat(OrganizationJobs.currentWorkspace()).contains(workspace);
                return List.of(due(workspace));
            });
        }
        when(erasures.eraseDue(1, 1)).thenThrow(new IllegalStateException("still referenced"));
        when(erasures.eraseDue(2, 2)).thenReturn(ConnectionErasures.Outcome.DONE);
        when(erasures.eraseDue(3, 3)).thenReturn(ConnectionErasures.Outcome.SKIPPED);

        sweeper().sweepNow();

        verify(cleanup).failed(1);
    }

    @Test
    void shouldReportFailureWhenAnOwnerHasRowsLeft() {
        when(workspaces.idsOfOrganization()).thenReturn(List.of(1L, 2L));
        when(connections.findDueErasures(1L, NOW)).thenReturn(List.of(due(1)));
        when(connections.findDueErasures(2L, NOW)).thenReturn(List.of(due(2)));
        when(erasures.eraseDue(1, 1)).thenReturn(ConnectionErasures.Outcome.MORE);
        when(erasures.eraseDue(2, 2)).thenReturn(ConnectionErasures.Outcome.DONE);
        var meters = new SimpleMeterRegistry();

        new ConnectionDataSweeper(
                        workspaces,
                        connections,
                        erasures,
                        new PrivacyJobMetrics(meters),
                        Clock.fixed(NOW, ZoneOffset.UTC))
                .sweepNow();

        for (String outcome : List.of("success", "incomplete", "failure")) {
            assertThat(meters.get("privacy.job.completed")
                            .tags("job", "connection_erasure", "outcome", outcome)
                            .counter()
                            .count())
                    .as(outcome)
                    .isEqualTo(outcome.equals("failure") ? 1 : 0);
        }
        assertThat(meters.get("privacy.job.affected")
                        .tag("job", "connection_erasure")
                        .counter()
                        .count())
                .isEqualTo(1);
    }

    /** The connection has ended already, so the request of the admin does not fail with its erasure. */
    @Test
    void shouldLeaveAFailedFirstTryToThePass() {
        when(erasures.eraseDue(1, 1)).thenThrow(new IllegalStateException("still referenced"));

        assertThatCode(() -> sweeper().eraseNow(1, 1)).doesNotThrowAnyException();

        verifyNoInteractions(cleanup);
    }

    @Test
    void shouldReportSuccessWhenNothingIsDue() {
        when(workspaces.idsOfOrganization()).thenReturn(List.of(1L));
        when(connections.findDueErasures(1L, NOW)).thenReturn(List.of());

        sweeper().sweepNow();

        verify(cleanup).ended(0, true);
    }

    @Test
    void shouldReportAFailureWhenItCannotReadWhatIsDue() {
        when(workspaces.idsOfOrganization()).thenReturn(List.of(1L));
        when(connections.findDueErasures(1L, NOW)).thenThrow(new IllegalStateException("database"));
        var sweeper = sweeper();

        assertThatThrownBy(sweeper::sweepNow).hasMessage("database");

        verify(cleanup).failed(0);
    }

    private ConnectionDataSweeper sweeper() {
        return new ConnectionDataSweeper(
                workspaces, connections, erasures, name -> cleanup, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static AwaitingErasure due(long id) {
        return new AwaitingErasure(id, id, IntegrationKind.SLACK);
    }
}
