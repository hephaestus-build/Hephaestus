package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.status;

import static de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures.messageUse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelHistorySyncService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelHistorySyncService.WorkspaceSyncSummary;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelMemberSync;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackChannelMetadataRefresher;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class SlackIntegrationSyncRunnerTest extends BaseUnitTest {

    private static final long WS = 55L;
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T999", 71L);

    @Mock
    private SlackChannelHistorySyncService history;

    @Mock
    private SlackChannelMetadataRefresher metadata;

    @Mock
    private SlackChannelMemberSync members;

    @Mock
    private MessageTeams teams;

    @Mock
    private SlackMonitoredChannelRepository channels;

    @Mock
    private SyncJobHandle handle;

    private SlackIntegrationSyncRunner runner;

    @BeforeEach
    void setUp() {
        runner = new SlackIntegrationSyncRunner(
                history,
                metadata,
                members,
                teams,
                channels,
                new SlackSyncProperties("0 0 4 * * *", 10, 15, Duration.ZERO, true, 5, true, 10));
        lenient().when(teams.findUse(WS)).thenReturn(messageUse(REF));
    }

    @Test
    void shouldRefreshMetadataAndReportProgressFromTheSummary() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 2, 1, 7L, 4, false, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(summary);

        runner.reconcile(REF, handle);

        verify(metadata).refreshWorkspace(eq(REF), any(), any());
        verify(members).readWorkspace(eq(REF), any());
        verify(handle).progress(eq(3), eq(3), any(SyncProgress.class));
        verify(handle, never()).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheSummaryHasFailedChannels() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(4, 1, 2, 2L, 4, true, 1);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(partial);

        runner.reconcile(REF, handle);

        verify(handle).progress(eq(3), eq(4), any(SyncProgress.class));
        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheRequestBudgetIsExhausted() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(3, 1, 2, 2L, 4, true, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(partial);

        runner.reconcile(REF, handle);

        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsCancellationObservedByTheSync() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 1, 2, 1L, 1, false, 0);
        when(history.syncWorkspace(eq(REF), any(), any(), eq(false))).thenReturn(summary);
        when(handle.isCancellationRequested()).thenReturn(true);

        runner.reconcile(REF, handle);

        verify(handle).reportCancelled();
    }

    @Test
    void shouldStopBeforeHistoryWhenTheConnectionChangesDuringMetadataRefresh() {
        when(teams.findUse(WS))
                .thenReturn(messageUse(REF))
                .thenReturn(messageUse(new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T999", 72L)));
        runner.reconcile(REF, handle);
        verify(metadata).refreshWorkspace(eq(REF), any(), any());
        verifyNoInteractions(history);
        verify(handle).reportWarnings();
    }

    @Test
    void shouldSkipMetadataWhenOnlyNewChannelsWait() {
        when(history.syncWorkspace(eq(REF), any(), any(), eq(true)))
                .thenReturn(new WorkspaceSyncSummary(1, 1, 0, 0L, 1, false, 0));
        runner.readWaiting(REF, handle);
        verifyNoInteractions(metadata);
        verify(handle).progress(eq(1), eq(1), any());
    }

    @Test
    void progressDetail_carriesEveryFieldOfTheSummary() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 1, 2, 7L, 4, true, 2);

        SyncProgress detail = SlackIntegrationSyncRunner.progressDetail(summary);

        assertThat(detail.phase()).isEqualTo(SyncPhase.CHANNELS);
        assertThat(detail.unitsCompleted()).isEqualTo(3);
        assertThat(detail.unitsTotal()).isEqualTo(3);
        assertThat(detail.currentStep())
                .isEqualTo("Synced 1 of 3 channels · 7 messages · 2 skipped · 2 failed · request budget used up");
    }

    @Test
    void progressDetail_usesSingularNounsWhenEachCountIsOne() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(1, 0, 1, 1L, 1, false, 1);

        SyncProgress detail = SlackIntegrationSyncRunner.progressDetail(summary);

        assertThat(detail.currentStep()).isEqualTo("Synced 0 of 1 channel · 1 message · 1 skipped · 1 failed");
    }
}
