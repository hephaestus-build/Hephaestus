package de.tum.cit.aet.hephaestus.mentor.slack.sync.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentor.slack.sync.SlackChannelHistorySyncService.WorkspaceSyncSummary;
import de.tum.cit.aet.hephaestus.mentor.slack.sync.SlackDataSyncScheduler;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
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
    private SlackDataSyncScheduler dataSyncScheduler;

    @Mock
    private SyncJobHandle handle;

    private SlackIntegrationSyncRunner runner;

    @BeforeEach
    void setUp() {
        runner = new SlackIntegrationSyncRunner(dataSyncScheduler);
    }

    @Test
    void reconcile_delegatesToSyncWorkspaceNowAndReportsProgressFromTheSummary() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 2, 1, 7L, 4, false, 0);
        when(dataSyncScheduler.syncWorkspaceNow(REF, handle)).thenReturn(summary);

        runner.reconcile(REF, handle, SyncJobType.RECONCILIATION);

        verify(dataSyncScheduler).syncWorkspaceNow(REF, handle);
        verify(handle).progress(eq(3), eq(3), any(SyncProgress.class));
        verify(handle, never()).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheSummaryHasFailedChannels() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(4, 1, 2, 2L, 4, true, 1);
        when(dataSyncScheduler.syncWorkspaceNow(REF, handle)).thenReturn(partial);

        runner.reconcile(REF, handle, SyncJobType.RECONCILIATION);

        verify(handle).progress(eq(3), eq(4), any(SyncProgress.class));
        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsWarningsWhenTheRequestBudgetIsExhausted() {
        WorkspaceSyncSummary partial = new WorkspaceSyncSummary(3, 1, 2, 2L, 4, true, 0);
        when(dataSyncScheduler.syncWorkspaceNow(REF, handle)).thenReturn(partial);

        runner.reconcile(REF, handle, SyncJobType.RECONCILIATION);

        verify(handle).reportWarnings();
    }

    @Test
    void reconcile_reportsCancellationObservedByTheSync() {
        WorkspaceSyncSummary summary = new WorkspaceSyncSummary(3, 1, 2, 1L, 1, false, 0);
        when(dataSyncScheduler.syncWorkspaceNow(REF, handle)).thenReturn(summary);
        when(handle.isCancellationRequested()).thenReturn(true);

        runner.reconcile(REF, handle, SyncJobType.RECONCILIATION);

        verify(handle).reportCancelled();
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
