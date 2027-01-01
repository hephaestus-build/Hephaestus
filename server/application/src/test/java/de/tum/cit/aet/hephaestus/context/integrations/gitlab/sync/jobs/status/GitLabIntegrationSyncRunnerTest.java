package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class GitLabIntegrationSyncRunnerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 42L;

    @Mock
    private GitLabInitializationService firstRead;

    @Mock
    private GitLabScopeSync scopeSync;

    @Mock
    private RecentRepositoryReads recentReads;

    @Mock
    private GitLabHistoricalBackfillService backfillService;

    @Mock
    private SyncJobHandle handle;

    @Mock
    private SyncSchedulerProperties schedule;

    private GitLabIntegrationSyncRunner runner;

    @BeforeEach
    void setUp() {
        runner = new GitLabIntegrationSyncRunner(firstRead, scopeSync, recentReads, backfillService, schedule);
    }

    @Test
    void shouldScheduleTheConnectionAndReadWaitingProjectsSeparately() {
        when(schedule.cron()).thenReturn("0 0 3 * * *");
        assertThat(runner.schedule()).isEqualTo("0 0 3 * * *");
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", 1L);
        when(recentReads.waitingRepositories(WORKSPACE_ID, 1L, IntegrationKind.GITLAB, null))
                .thenReturn(List.of(SyncTargetTestBuilder.syncTarget().id(77L).build()));
        assertThat(runner.sourcesWait(new Receiver(WORKSPACE_ID, 1L))).isTrue();
        runner.readWaiting(ref, handle);
        verify(scopeSync).readWaiting(WORKSPACE_ID, Set.of(77L), handle);
        verifyNoInteractions(firstRead);
    }

    @Test
    void shouldDiscoverProjectsBeforeTheFirstSync() {
        var ref = new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", 1L);
        when(handle.firstRead()).thenReturn(true);
        runner.reconcile(ref, handle);
        verify(firstRead).syncNewConnection(WORKSPACE_ID, handle);
        verifyNoInteractions(scopeSync);
    }

    /** A cancel that arrived after the scope sync's last checkpoint stopped nothing, so the runner does not report it. */
    @Test
    void reconcile_leavesTheCancelToTheScopeSyncsCheckpoints() {
        WorkspaceConnectionRef ref =
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", 1L);
        lenient().when(handle.isCancellationRequested()).thenReturn(true);

        runner.reconcile(ref, handle);

        verify(scopeSync).syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
        verify(handle, never()).reportCancelled();
    }

    @Nested
    class Backfill {

        private final WorkspaceConnectionRef ref =
                new WorkspaceConnectionRef(IntegrationKind.GITLAB, WORKSPACE_ID, "gitlab.com:1", 1L);

        @Test
        void supportsBackfill_isAlwaysOfferedIndependentlyOfTheScheduledCycleFlag() {
            // The flag gates the scheduled cycle, not the capability: an administratively paused cycle
            // must still be resumable by hand, which is what runBackfillPass honors.
            assertThat(runner.supportsBackfill()).isTrue();
        }

        /**
         * "Run backfill" must drive to completion: the runner loops passes until one advances nothing,
         * matching {@code GitHubIntegrationSyncRunner#backfill} rather than running a single batch per
         * click.
         */
        @Test
        void keepsRunningPassesWhileRepositoriesAdvance_andStopsOnTheFirstUnproductiveOne() {
            when(backfillService.runBackfillPass(eq(WORKSPACE_ID), eq(handle))).thenReturn(2, 1, 0);

            runner.backfill(ref, handle);

            verify(backfillService, times(3)).runBackfillPass(WORKSPACE_ID, handle);
            verify(handle, never()).reportCancelled();
            // The unproductive pass is the loop's termination condition, not a failure, so a job that
            // advanced something finalizes as a clean success. (In production each repository's second
            // pass is gated by GitLabHistoricalBackfillService's five-minute COOLDOWN_NORMAL, so one
            // click still drains only one batch per repository.)
            verify(handle, never()).reportWarnings();
        }

        @Test
        void jobThatAdvancedNothingAtAll_reportsWarningsSoItDoesNotLookLikeACleanSuccess() {
            var originalIds = Set.of(7L);
            when(backfillService.pendingTargetIds(WORKSPACE_ID)).thenReturn(originalIds);
            when(backfillService.hasPendingTargets(WORKSPACE_ID, originalIds)).thenReturn(true);
            when(backfillService.runBackfillPass(eq(WORKSPACE_ID), eq(handle))).thenReturn(0);

            runner.backfill(ref, handle);

            verify(backfillService, times(1)).runBackfillPass(WORKSPACE_ID, handle);
            verify(handle).reportWarnings();
            verify(handle, never()).reportCancelled();
        }

        @Test
        void shouldPreserveOriginalPendingMonitorIdsBeforeRepairAndPasses() {
            var originalIds = Set.of(7L);
            when(backfillService.pendingTargetIds(WORKSPACE_ID))
                    .thenReturn(originalIds)
                    .thenReturn(Set.of(8L));
            when(backfillService.hasPendingTargets(WORKSPACE_ID, originalIds)).thenReturn(true);

            runner.backfill(ref, handle);

            var order = inOrder(backfillService);
            order.verify(backfillService).pendingTargetIds(WORKSPACE_ID);
            order.verify(backfillService).repairCompletedRepositories(WORKSPACE_ID, handle);
            order.verify(backfillService).runBackfillPass(WORKSPACE_ID, handle);
            order.verify(backfillService).hasPendingTargets(WORKSPACE_ID, originalIds);
            verify(backfillService, times(1)).pendingTargetIds(WORKSPACE_ID);
            verify(handle).reportWarnings();
        }

        @Test
        void shouldNotWarnWhenTheOriginalMonitorIsGoneEvenIfItsReplacementIsPending() {
            var originalIds = Set.of(7L);
            when(backfillService.pendingTargetIds(WORKSPACE_ID))
                    .thenReturn(originalIds)
                    .thenReturn(Set.of(8L));
            when(backfillService.hasPendingTargets(WORKSPACE_ID, originalIds)).thenReturn(false);

            runner.backfill(ref, handle);

            verify(backfillService).hasPendingTargets(WORKSPACE_ID, originalIds);
            verify(handle, never()).reportWarnings();
        }

        /** The loop must re-poll cancellation every iteration, not just before the first pass. */
        @Test
        void cancellationRequestedBetweenPasses_stopsLoopingAndReportsCancelled() {
            when(handle.isCancellationRequested()).thenReturn(false, false, true);
            when(backfillService.runBackfillPass(eq(WORKSPACE_ID), eq(handle))).thenReturn(3);

            runner.backfill(ref, handle);

            // Two productive passes, then the cancel checkpoint ends the loop — without the per-iteration
            // check this would spin on a service that keeps reporting progress.
            verify(backfillService, times(2)).runBackfillPass(WORKSPACE_ID, handle);
            verify(handle).reportCancelled();
            // An abort is not a warning — the job must finalize CANCELLED, not SUCCEEDED_WITH_WARNINGS.
            verify(handle, never()).reportWarnings();
        }

        @Test
        void cancellationRequestedBeforeTheFirstPass_neverTouchesTheVendor() {
            when(handle.isCancellationRequested()).thenReturn(true);

            runner.backfill(ref, handle);

            verify(backfillService, never()).runBackfillPass(anyLong(), any());
            verify(handle).reportCancelled();
            verify(handle, never()).reportWarnings();
        }
    }
}
