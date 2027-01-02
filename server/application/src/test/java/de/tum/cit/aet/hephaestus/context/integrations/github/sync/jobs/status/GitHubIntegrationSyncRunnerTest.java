package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.GitHubScopeSync;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.BackfillPageObserver;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.GitHubHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning.GitHubPlanningSync;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;

class GitHubIntegrationSyncRunnerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;

    @Mock
    private GitHubDataSyncService dataSync;

    @Mock
    private GitHubScopeSync scopeSync;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private RecentRepositoryReads recentReads;

    @Mock
    private GitHubHistoricalBackfillService backfillService;

    @Mock
    private SyncJobHandle handle;

    @Mock
    private GitHubPlanningSync planning;

    private GitHubIntegrationSyncRunner runner;
    private WorkspaceConnectionRef ref;

    @BeforeEach
    void setUp() {
        SyncSchedulerProperties properties = new SyncSchedulerProperties(
                7, "0 0 3 * * *", 15, new BackfillProperties(true, 50, 100, 60), new FilterProperties(Set.of()));
        runner = new GitHubIntegrationSyncRunner(
                dataSync, scopeSync, syncTargetProvider, recentReads, backfillService, properties, planning);
        ref = new WorkspaceConnectionRef(IntegrationKind.GITHUB, WORKSPACE_ID, "100", 1L);
    }

    private static SyncTarget pendingTarget(long id, String repoName) {
        // issueBackfillHighWaterMark left null (not initialized) -> isBackfillComplete() == false
        return SyncTargetTestBuilder.syncTarget()
                .id(id)
                .scopeId(WORKSPACE_ID)
                .repositoryNameWithOwner(repoName)
                .build();
    }

    @Nested
    class Reconcile {

        @Test
        void leavesTheCancelToTheCheckpointsOfTheScopeSync() {
            // A cancel that arrives after the last checkpoint skipped nothing, so the runner never infers one.
            runner.reconcile(ref, handle);

            verify(scopeSync).syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
            verify(handle).firstRead();
        }

        @Test
        void shouldDiscoverTheInstallationOnTheFirstRead() {
            when(handle.firstRead()).thenReturn(true);
            runner.reconcile(ref, handle);
            verify(scopeSync).syncNewConnection(WORKSPACE_ID, handle);
        }
    }

    @Test
    void shouldReadOnlyRepositoriesStillWaitingWhenTheJobStarts() {
        var removed = pendingTarget(1, "acme/removed");
        var added = pendingTarget(2, "acme/new");
        when(recentReads.waitingRepositories(WORKSPACE_ID, ref.connectionId(), ref.kind(), null))
                .thenReturn(List.of(removed))
                .thenReturn(List.of(added));
        when(dataSync.syncAddedTarget(added)).thenReturn(true);

        assertThat(runner.schedule()).isEqualTo("0 0 3 * * *");
        assertThat(runner.sourcesWait(new Receiver(WORKSPACE_ID, ref.connectionId())))
                .isTrue();
        runner.readWaiting(ref, handle);

        verify(dataSync).syncAddedTarget(added);
        verify(dataSync, never()).syncAddedTarget(removed);
        verifyNoInteractions(scopeSync);
    }

    @Nested
    class Backfill {

        @Test
        void supportsBackfill_isStillOfferedWhenTheScheduledCycleIsDisabled() {
            SyncSchedulerProperties cycleDisabled = new SyncSchedulerProperties(
                    7, "0 0 3 * * *", 15, new BackfillProperties(false, 50, 100, 60), new FilterProperties(Set.of()));
            GitHubIntegrationSyncRunner runnerWithCycleDisabled = new GitHubIntegrationSyncRunner(
                    dataSync, scopeSync, syncTargetProvider, recentReads, backfillService, cycleDisabled, planning);

            // hephaestus.sync.backfill.enabled gates the scheduled cycle, not the capability —
            // GitHubHistoricalBackfillService#runBackfillBatch deliberately ignores it, so an
            // administratively paused cycle must stay resumable by hand.
            assertThat(runnerWithCycleDisabled.supportsBackfill()).isTrue();
        }

        @Test
        void runsUntilNoRepositoriesArePending() {
            SyncTarget targetA = pendingTarget(1L, "acme/repo-a");
            SyncTarget targetB = pendingTarget(2L, "acme/repo-b");
            // The runner re-reads the scope once per outer pass and again after each repository's batch
            // (to fold in the checkpoints that batch just persisted): 1 + 2 reads for the first pass,
            // then an empty scope so the second pass finds nothing pending and stops.
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(targetA, targetB))
                    .thenReturn(List.of(targetA, targetB))
                    .thenReturn(List.of(targetA, targetB))
                    .thenReturn(List.of());
            when(handle.isCancellationRequested()).thenReturn(false);
            when(backfillService.runBackfillBatch(any(), anyInt(), any())).thenReturn(true);

            runner.backfill(ref, handle);

            verify(backfillService).runBackfillBatch(eq(targetA), eq(50), any());
            verify(backfillService).runBackfillBatch(eq(targetB), eq(50), any());
            // itemsTotal stays null because neither target has captured a high-water mark yet.
            verify(handle, times(2)).progress(any(), isNull(), any());
            verify(handle, never()).reportCancelled();
        }

        @Test
        void stopsProcessingRemainingRepositoriesOnceCancelled() {
            SyncTarget targetA = pendingTarget(1L, "acme/repo-a");
            SyncTarget targetB = pendingTarget(2L, "acme/repo-b");
            SyncTarget targetC = pendingTarget(3L, "acme/repo-c");
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(targetA, targetB, targetC));
            // outer-check(false) -> inner: targetA(false, processed) -> targetB(true, cancel: break) ->
            // outer-check(true, stop)
            when(handle.isCancellationRequested())
                    .thenReturn(false)
                    .thenReturn(false)
                    .thenReturn(true)
                    .thenReturn(true);
            when(backfillService.runBackfillBatch(any(), anyInt(), any())).thenReturn(true);

            runner.backfill(ref, handle);

            verify(backfillService, times(1)).runBackfillBatch(any(), anyInt(), any());
            verify(backfillService).runBackfillBatch(eq(targetA), anyInt(), any());
            verify(backfillService, never()).runBackfillBatch(eq(targetB), anyInt(), any());
            verify(backfillService, never()).runBackfillBatch(eq(targetC), anyInt(), any());
            verify(handle).reportCancelled();
        }

        @Test
        void cancelledBeforeFirstBatch_neverCallsRunBackfillBatch() {
            when(handle.isCancellationRequested()).thenReturn(true);

            runner.backfill(ref, handle);

            verify(backfillService, never()).runBackfillBatch(any(), anyInt(), any());
            verify(syncTargetProvider, never()).getSyncTargetsForScope(any(), eq(IntegrationKind.GITHUB));
            verify(handle).reportCancelled();
        }

        @Test
        void noProgressAcrossAllPendingRepositories_stopsInsteadOfSpinning() {
            SyncTarget targetA = pendingTarget(1L, "acme/repo-a");
            SyncTarget targetB = pendingTarget(2L, "acme/repo-b");
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(targetA, targetB));
            when(handle.isCancellationRequested()).thenReturn(false);
            when(backfillService.runBackfillBatch(any(), anyInt(), any())).thenReturn(false);

            runner.backfill(ref, handle);

            // Exactly one outer pass: one scope read to open it, plus one checkpoint refresh per
            // repository. A second pass would read the scope a fourth time.
            verify(syncTargetProvider, times(3)).getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB);
            verify(backfillService, times(2)).runBackfillBatch(any(), anyInt(), any());
            verify(handle).reportWarnings();
        }
    }

    /**
     * The runner's half of the per-page contract — the actual fix for a backfill that looked frozen for
     * minutes and then completed all at once.
     */
    @Nested
    class PerPageReporting {

        private SyncTarget initializedTarget(long id, String repoName, Integer issueHwm, Integer issueCheckpoint) {
            return SyncTargetTestBuilder.syncTarget()
                    .id(id)
                    .scopeId(WORKSPACE_ID)
                    .repositoryNameWithOwner(repoName)
                    .issueBackfillHighWaterMark(issueHwm)
                    .issueBackfillCheckpoint(issueCheckpoint)
                    .pullRequestBackfillHighWaterMark(0)
                    .pullRequestBackfillCheckpoint(0)
                    .build();
        }

        /** Drives the observer the runner hands to the backfill service, as pages would. */
        private void answerWithPages(SyncTarget target, int... lowestNumbersSeen) {
            when(backfillService.runBackfillBatch(eq(target), anyInt(), any())).thenAnswer(inv -> {
                BackfillPageObserver observer = inv.getArgument(2);
                for (int i = 0; i < lowestNumbersSeen.length; i++) {
                    observer.onPageComplete(
                            target.id(),
                            target.repositoryNameWithOwner(),
                            SyncPhase.ISSUES,
                            lowestNumbersSeen[i],
                            (i + 1) * 100);
                }
                return true;
            });
        }

        @Test
        void reportsOncePerVendorPageRatherThanOncePerBatch() {
            SyncTarget target = initializedTarget(1L, "acme/repo", 100, 100);
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(target))
                    .thenReturn(List.of());
            answerWithPages(target, 80, 60, 40);

            runner.backfill(ref, handle);

            // Three pages => three reports, plus the batch-boundary report. The runner deliberately does
            // not throttle: the handle owns the write budget.
            verify(handle, times(4)).progress(any(), any(), any(SyncProgress.class));
        }

        @Test
        void reportsDeterminateTotalsFromThePersistedHighWaterMarks() {
            SyncTarget target = initializedTarget(1L, "acme/repo", 100, 100);
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(target))
                    .thenReturn(List.of());
            answerWithPages(target, 60);

            runner.backfill(ref, handle);

            ArgumentCaptor<Integer> processed = ArgumentCaptor.forClass(Integer.class);
            ArgumentCaptor<Integer> total = ArgumentCaptor.forClass(Integer.class);
            verify(handle, atLeastOnce()).progress(processed.capture(), total.capture(), any(SyncProgress.class));

            // Determinate, so the UI can draw a real bar instead of an eternal spinner: issues walked
            // from #100 down to #60 is 40 of 100 done.
            assertThat(total.getAllValues().getFirst()).isEqualTo(100);
            assertThat(processed.getAllValues().getFirst()).isEqualTo(40);
        }

        @Test
        void reportsAHumanNarrativeNamingTheRepositoryAndTheNumberRange() {
            SyncTarget target = initializedTarget(1L, "ls1intum/Artemis", 4812, 4812);
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(target))
                    .thenReturn(List.of());
            answerWithPages(target, 3200);

            runner.backfill(ref, handle);

            ArgumentCaptor<SyncProgress> captor = ArgumentCaptor.forClass(SyncProgress.class);
            verify(handle, atLeastOnce()).progress(any(), any(), captor.capture());
            SyncProgress first = captor.getAllValues().getFirst();

            // currentStep is the one string the UI renders — it has to stand alone as a sentence.
            assertThat(first.currentStep()).isEqualTo("Backfilling ls1intum/Artemis: issues #4812 → #3200");
            assertThat(first.phase()).isEqualTo(SyncPhase.ISSUES);
            assertThat(first.currentRepository()).isEqualTo("ls1intum/Artemis");
        }

        @Test
        void uninitializedTarget_reportsNullTotalRatherThanFakingADenominator() {
            SyncTarget target = pendingTarget(1L, "acme/repo");
            when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(target))
                    .thenReturn(List.of());
            answerWithPages(target, 60);

            runner.backfill(ref, handle);

            verify(handle, atLeastOnce()).progress(any(), isNull(), any(SyncProgress.class));
        }
    }
}
