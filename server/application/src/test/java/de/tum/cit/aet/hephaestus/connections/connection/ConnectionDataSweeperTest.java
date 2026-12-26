package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConnectionErasureRuns;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.AwaitingErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** What each pass reports to the privacy-job alert. */
class ConnectionDataSweeperTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-12-22T12:00:00Z");

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ConnectionErasures erasures;

    @Mock
    private ConnectionErasureRuns runs;

    @Test
    void shouldReportAFailureAndEraseTheRestWhenOneErasureFails() {
        when(connections.findDueErasures(NOW)).thenReturn(List.of(due(1), due(2), due(3)));
        when(erasures.eraseDue(1, 1)).thenThrow(new IllegalStateException("still referenced"));
        when(erasures.eraseDue(2, 2)).thenReturn(ConnectionErasures.Outcome.DONE);
        when(erasures.eraseDue(3, 3)).thenReturn(ConnectionErasures.Outcome.SKIPPED);

        sweeper().sweepNow();

        verify(runs).ended(1, false);
    }

    @Test
    void shouldReportAnIncompletePassWhenAnOwnerHasRowsLeft() {
        when(connections.findDueErasures(NOW)).thenReturn(List.of(due(1), due(2)));
        when(erasures.eraseDue(1, 1)).thenReturn(ConnectionErasures.Outcome.MORE);
        when(erasures.eraseDue(2, 2)).thenReturn(ConnectionErasures.Outcome.DONE);
        var reports = new ArrayList<String>();

        new ConnectionDataSweeper(
                        connections,
                        erasures,
                        (erased, complete) -> reports.add("erased=" + erased + " complete=" + complete),
                        Clock.fixed(NOW, ZoneOffset.UTC))
                .sweepNow();

        assertThat(reports).containsExactly("erased=1 complete=false");
    }

    /** The connection has ended already, so the request of the admin does not fail with its erasure. */
    @Test
    void shouldLeaveAFailedFirstTryToThePass() {
        when(erasures.eraseDue(1, 1)).thenThrow(new IllegalStateException("still referenced"));

        assertThatCode(() -> sweeper().eraseNow(1, 1)).doesNotThrowAnyException();

        verifyNoInteractions(runs);
    }

    @Test
    void shouldReportSuccessWhenNothingIsDue() {
        when(connections.findDueErasures(NOW)).thenReturn(List.of());

        sweeper().sweepNow();

        verify(runs).ended(0, true);
    }

    @Test
    void shouldReportAFailureWhenItCannotReadWhatIsDue() {
        when(connections.findDueErasures(NOW)).thenThrow(new IllegalStateException("database"));
        var sweeper = sweeper();

        assertThatThrownBy(sweeper::sweepNow).hasMessage("database");

        verify(runs).ended(0, false);
    }

    private ConnectionDataSweeper sweeper() {
        return new ConnectionDataSweeper(connections, erasures, runs, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static AwaitingErasure due(long id) {
        return new AwaitingErasure(id, id, IntegrationKind.SLACK);
    }
}
