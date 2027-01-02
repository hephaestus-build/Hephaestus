package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** What each run does with a workspace that fails, and what it reports to the privacy-job alert. */
class SlackRetentionSweeperTest extends BaseUnitTest {
    @Mock
    private Workspaces workspaces;

    @Mock
    private MessageHistory connections;

    @Mock
    private SlackRetentionPurger purger;

    @Mock
    private CleanupRuns runs;

    @Mock
    private CleanupRuns.Cleanup cleanup;

    private SlackRetentionSweeper sweeper;

    @BeforeEach
    void setUp() {
        when(runs.cleanup("slack_message_retention")).thenReturn(cleanup);
        sweeper = new SlackRetentionSweeper(
                workspaces, new SlackHistory(connections, new Retention(12, 90)), purger, runs);
    }

    @Test
    void shouldDeleteInTheOtherWorkspacesAndReportAFailureWhenOneFails() {
        foundWorkspaces(1L, 2L);
        when(purger.purgeWorkspaceBefore(eq(1L), any())).thenThrow(new IllegalStateException("no workspace is bound"));
        when(purger.purgeWorkspaceBefore(eq(2L), any())).thenReturn(3L);

        assertThat(sweeper.sweepNow()).isEqualTo(3);

        verify(cleanup).failed(3);
        verifyNoMoreInteractions(cleanup);
    }

    @Test
    void shouldReportSuccessWhenEachWorkspaceEnds() {
        foundWorkspaces(1L, 2L);
        when(purger.purgeWorkspaceBefore(eq(1L), any())).thenReturn(0L);
        when(purger.purgeWorkspaceBefore(eq(2L), any())).thenReturn(3L);

        sweeper.sweepNow();

        verify(cleanup).ended(3, true);
        verifyNoMoreInteractions(cleanup);
    }

    @Test
    void shouldReportAFailureWhenItCannotFindTheWorkspaces() {
        when(workspaces.idsOfOrganization()).thenThrow(new IllegalStateException("the database is down"));

        assertThatThrownBy(() -> sweeper.sweepNow()).isInstanceOf(IllegalStateException.class);

        verify(cleanup).failed(0);
        verifyNoMoreInteractions(cleanup);
    }

    private void foundWorkspaces(Long... ids) {
        when(workspaces.idsOfOrganization()).thenReturn(List.of(ids));
        when(connections.retentionDays(1)).thenReturn(OptionalInt.empty());
        when(connections.retentionDays(2)).thenReturn(OptionalInt.empty());
    }
}
