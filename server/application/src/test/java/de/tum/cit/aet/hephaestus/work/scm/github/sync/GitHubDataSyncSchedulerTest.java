package de.tum.cit.aet.hephaestus.work.scm.github.sync;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.github.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncContextProvider.SyncContext;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;

class GitHubDataSyncSchedulerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private SyncContextProvider syncContextProvider;

    @Mock
    private WorkspaceRepositoryMonitorService repositoryMonitors;

    @Mock
    private GitHubDataSyncService dataSyncService;

    @Mock
    private GitHubDeletionSweepService deletionSweepService;

    @Mock
    private GitHubSubIssueSyncService subIssueSyncService;

    @Mock
    private GitHubIssueTypeSyncService issueTypeSyncService;

    @Mock
    private GitHubIssueDependencySyncService issueDependencySyncService;

    @Mock
    private GitHubTeamSyncService teamSyncService;

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    @Mock
    private SourceConnections sources;

    @Mock
    private SyncJobService syncJobService;

    @Mock
    private GitHubHeadCheckRunsReread headCheckRunsReread;

    private GitHubScopeSync scopeSync;

    private ConnectionFencingToken connection =
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITHUB, 0L, 0L);

    private GitHubDataSyncScheduler scheduler;

    @BeforeEach
    void setUp() {
        // The fan-out starts no workspace sync once the job service is stopping.
        lenient().when(syncJobService.isRunning()).thenReturn(true);
        lenient()
                .when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(100L, null, true))
                .thenReturn(true);
        SyncSchedulerProperties properties = new SyncSchedulerProperties(
                true,
                7,
                "0 0 3 * * *",
                15,
                new BackfillProperties(false, 50, 100, 60),
                new FilterProperties(Set.of(), Set.of()));

        scopeSync = new GitHubScopeSync(
                syncTargetProvider,
                syncContextProvider,
                repositoryMonitors,
                dataSyncService,
                deletionSweepService,
                subIssueSyncService,
                issueTypeSyncService,
                issueDependencySyncService,
                teamSyncService,
                graphQlClientProvider,
                headCheckRunsReread,
                SourceWritesFixture.over(new PassThroughTransactionTemplate(), () -> connection));
        scheduler = new GitHubDataSyncScheduler(
                syncTargetProvider,
                properties,
                Runnable::run, // synchronous executor — deterministic assertions, no timing flakiness
                sources,
                syncJobService,
                scopeSync);

        // Skip the sub-issue/dependency gate — irrelevant to job-recording behavior, avoids stubbing
        // subIssueSyncService/issueDependencySyncService for every test.
        lenient().when(graphQlClientProvider.isRateLimitCritical(WORKSPACE_ID)).thenReturn(true);
        lenient().when(syncContextProvider.wrapWithContext(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static SyncSession session() {
        // Blank accountLogin -> the scheduler's syncTeams short-circuits without needing
        // teamSyncService/organizationRepository stubs.
        return new SyncSession(
                WORKSPACE_ID,
                "acme-workspace",
                "Acme",
                "",
                100L,
                null,
                List.of(),
                new SyncContext(WORKSPACE_ID, "acme-workspace", "Acme", 100L));
    }

    @Nested
    class RecordsJob {

        @Test
        void activeConnectionPresent_recordsReconciliationScheduledJobAndRunsBody() {
            when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.of(gitHubApp(CONNECTION_ID, 100L)));
            when(syncTargetProvider.getSyncSessions(IntegrationKind.GITHUB)).thenReturn(List.of(session()));
            doAnswer(invocation -> {
                        Consumer<Object> body = invocation.getArgument(1);
                        body.accept(null); // no assertions in the runner body need a real SyncJobHandle
                        return null;
                    })
                    .when(syncJobService)
                    .run(any(), any());

            scheduler.syncDataCron();

            verify(syncJobService)
                    .run(
                            argThat((SyncJobRequest req) -> req.workspaceId() == WORKSPACE_ID
                                    && req.connectionId() == CONNECTION_ID
                                    && req.kind() == IntegrationKind.GITHUB
                                    && req.type() == SyncJobType.RECONCILIATION
                                    && req.trigger() == SyncJobTrigger.SCHEDULED),
                            any());
            verify(issueTypeSyncService).syncIssueTypesForScope(WORKSPACE_ID);
        }
    }

    @Nested
    class SkipsOnConflict {

        @Test
        void activeSyncJobAlreadyRunning_skipsScopeWithoutRunningBodyOrThrowing() {
            when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.of(gitHubApp(CONNECTION_ID, 100L)));
            when(syncTargetProvider.getSyncSessions(IntegrationKind.GITHUB)).thenReturn(List.of(session()));

            SyncJob activeJob = new SyncJob(
                    WORKSPACE_ID,
                    CONNECTION_ID,
                    IntegrationKind.GITHUB,
                    SyncJobType.RECONCILIATION,
                    SyncJobTrigger.MANUAL,
                    null);
            activeJob.setId(77L);
            doThrow(new SyncJobConflictException(activeJob))
                    .when(syncJobService)
                    .run(any(), any());

            assertThatCode(() -> scheduler.syncDataCron()).doesNotThrowAnyException();

            verify(issueTypeSyncService, never()).syncIssueTypesForScope(anyLong());
        }
    }

    @Nested
    class NoActiveConnection {

        @Test
        void shouldSkipSyncWhenConnectionDisappearsAfterEnumeration() {
            when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITHUB)).thenReturn(Optional.empty());
            when(syncTargetProvider.getSyncSessions(IntegrationKind.GITHUB)).thenReturn(List.of(session()));

            scheduler.syncDataCron();

            verify(syncJobService, never()).run(any(), any());
            verifyNoInteractions(syncContextProvider, issueTypeSyncService, deletionSweepService);
        }
    }

    /**
     * The deletion sweep is the only thing separating a RECONCILIATION from an INITIAL pass; these
     * tests pin that difference to the job type.
     */
    @Nested
    class DeletionSweep {

        @Mock
        private SyncExecutionHandle handle;

        @BeforeEach
        void stubSession() {
            when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.of(session()));
            // Override the outer setUp's critical-rate-limit stub. That gate warns on its own, which
            // would make "did the sweep warn?" unanswerable — two warnings and no way to tell whose.
            lenient()
                    .when(graphQlClientProvider.isRateLimitCritical(WORKSPACE_ID))
                    .thenReturn(false);
        }

        @Test
        void shouldLeaveTrackedFailureLoggingToTheJobBoundary() {
            var failure = new IllegalStateException("synthetic sync failure");
            doThrow(failure).when(syncContextProvider).setContext(any());
            Logger logger = (Logger) LoggerFactory.getLogger(GitHubScopeSync.class);
            var appender = new ListAppender<ILoggingEvent>();
            appender.start();
            logger.addAppender(appender);
            try {
                assertThatThrownBy(() -> scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL))
                        .isInstanceOf(IllegalStateException.class)
                        .hasCause(failure);
                assertThat(appender.list).noneMatch(event -> event.getThrowableProxy() != null);
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }
        }

        @Test
        void shouldSweepForDeletionsWhenReconciliation() {
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle))
                    .thenReturn(new GitHubDeletionSweepService.SweepOutcome(2, 1, false, 0));

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(deletionSweepService).sweepScope(WORKSPACE_ID, handle);
            // A sweep that verified every repository is a clean pass, not a degraded one.
            verify(handle, never()).reportWarnings();
        }

        @Test
        void shouldNotSweepForDeletionsWhenInitial() {
            // A first sync has nothing stale to retire, and every row it has not fetched yet would look
            // deleted to a set difference — sweeping here would delete the mirror it is building.
            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(deletionSweepService, never()).sweepScope(anyLong(), any());
        }

        @Test
        void shouldReportWarningsWhenSweepCouldNotVerifyEveryRepository() {
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle))
                    .thenReturn(new GitHubDeletionSweepService.SweepOutcome(0, 0, true, 0));

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            // A reconciliation that could not verify a repository has not fully reconciled; saying so
            // is the difference between a degraded pass and a false clean bill of health.
            verify(handle).reportWarnings();
        }
    }

    /**
     * A requested cancel is recorded only by a checkpoint that skips work. Each case sets the request from inside
     * the operation under test, so the order is fixed and no timer decides it.
     */
    @Nested
    class Cancellation {

        @Mock
        private SyncExecutionHandle handle;

        private final AtomicBoolean requested = new AtomicBoolean();

        @BeforeEach
        void stubHandle() {
            lenient().doCallRealMethod().when(handle).stopsHere();
            lenient().when(handle.isCancellationRequested()).thenAnswer(ignored -> requested.get());
            lenient()
                    .when(graphQlClientProvider.isRateLimitCritical(WORKSPACE_ID))
                    .thenReturn(false);
        }

        private void stubSession(String accountLogin, List<SyncTarget> targets) {
            when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.of(new SyncSession(
                            WORKSPACE_ID,
                            "acme-workspace",
                            "Acme",
                            accountLogin,
                            100L,
                            null,
                            targets,
                            new SyncContext(WORKSPACE_ID, "acme-workspace", "Acme", 100L))));
        }

        private static SyncTarget target(long id, String repositoryNameWithOwner) {
            return SyncTargetTestBuilder.syncTarget()
                    .id(id)
                    .scopeId(WORKSPACE_ID)
                    .repositoryNameWithOwner(repositoryNameWithOwner)
                    .build();
        }

        @Test
        void shouldSyncTheRepositoriesThatTheInstallationHasAfterTheComparison() {
            SyncTarget lost = target(1L, "acme/lost");
            SyncTarget added = target(2L, "acme/added");
            stubSession("", List.of(lost));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(100L, null, true))
                    .thenAnswer(ignored -> {
                        stubSession("", List.of(added));
                        return true;
                    });
            when(dataSyncService.syncSyncTarget(added)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(dataSyncService).syncSyncTarget(added);
            verify(dataSyncService, never()).syncSyncTarget(lost);
        }

        @Test
        void shouldSyncTheKnownRepositoriesWithAWarningWhenTheComparisonDidNotFinish() {
            SyncTarget known = target(1L, "acme/known");
            stubSession("", List.of(known));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(100L, null, true))
                    .thenReturn(false);
            when(dataSyncService.syncSyncTarget(known)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(handle).reportWarnings(any(SyncProgress.class));
            verify(dataSyncService).syncSyncTarget(known);
        }

        @Test
        void shouldSyncTheKnownRepositoriesWithAWarningWhenTheComparisonFails() {
            SyncTarget known = target(1L, "acme/known");
            stubSession("", List.of(known));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(100L, null, true))
                    .thenThrow(new CannotAcquireLockException("workspace"));
            when(dataSyncService.syncSyncTarget(known)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(handle).reportWarnings(any(SyncProgress.class));
            verify(dataSyncService).syncSyncTarget(known);
        }

        @Test
        void shouldStopTheSyncWhenTheConnectionEndsDuringTheComparison() {
            stubSession("", List.of(target(1L, "acme/known")));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(100L, null, true))
                    .thenThrow(new ConnectionEndedException(WORKSPACE_ID));

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(handle).reportCancelled();
            verify(dataSyncService, never()).syncSyncTarget(any());
        }

        @Test
        void shouldLeaveTheFinishedRunUnreportedWhenTheCancelArrivesAfterTheLastCheckpoint() {
            stubSession("", List.of());
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle)).thenAnswer(ignored -> {
                requested.set(true);
                return new GitHubDeletionSweepService.SweepOutcome(0, 0, false, 0);
            });

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(deletionSweepService).sweepScope(WORKSPACE_ID, handle);
            verify(handle, never()).reportCancelled();
        }

        @Test
        void shouldRecordTheCancelAndSkipTheRemainingRepositoriesWhenItArrivesDuringTheFirst() {
            SyncTarget first = target(1L, "acme/first");
            SyncTarget second = target(2L, "acme/second");
            stubSession("", List.of(first, second));
            when(dataSyncService.syncSyncTarget(first)).thenAnswer(ignored -> {
                requested.set(true);
                return true;
            });

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(dataSyncService, never()).syncSyncTarget(second);
            verify(deletionSweepService, never()).sweepScope(anyLong(), any());
            verify(handle, atLeastOnce()).reportCancelled();
        }

        /** A list that is not whole can miss the teams of the workspace, so the sync does not count as finished. */
        @Test
        void shouldRecordTheTeamSyncOnlyWhenGitHubListedEveryTeam() {
            stubSession("acme", List.of());
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle))
                    .thenReturn(new GitHubDeletionSweepService.SweepOutcome(0, 0, false, 0));
            when(teamSyncService.syncTeamsForOrganization(WORKSPACE_ID, "acme"))
                    .thenReturn(OptionalInt.empty(), OptionalInt.of(0));

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
            verify(syncTargetProvider, never()).updateTeamsSyncTimestamp(anyLong(), any());

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
            verify(syncTargetProvider).updateTeamsSyncTimestamp(eq(WORKSPACE_ID), any());
        }

        @Test
        void shouldRecordTheCancelAndSkipTheSweepWhenItArrivesDuringTheTeams() {
            stubSession("acme", List.of());
            when(teamSyncService.syncTeamsForOrganization(WORKSPACE_ID, "acme")).thenAnswer(ignored -> {
                requested.set(true);
                return OptionalInt.of(0);
            });

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(subIssueSyncService, never()).syncSubIssuesForScope(anyLong());
            verify(deletionSweepService, never()).sweepScope(anyLong(), any());
            verify(handle, atLeastOnce()).reportCancelled();
        }

        @Test
        void shouldSyncTheRepositoryAgainAndThenTheNextWhenTheTokenIsReplacedDuringIt() {
            SyncTarget first = target(1L, "acme/first");
            SyncTarget second = target(2L, "acme/second");
            stubSession("", List.of(first, second));
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle))
                    .thenReturn(new GitHubDeletionSweepService.SweepOutcome(2, 0, false, 0));
            when(dataSyncService.syncSyncTarget(first))
                    .thenAnswer(ignored -> {
                        connection = new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITHUB, 0L, 1L);
                        throw new ConnectionEndedException(WORKSPACE_ID);
                    })
                    .thenReturn(true);
            when(dataSyncService.syncSyncTarget(second)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(dataSyncService, times(2)).syncSyncTarget(first);
            verify(dataSyncService).syncSyncTarget(second);
            verify(handle, never()).reportCancelled();
            verify(handle, never()).reportWarnings();
        }

        /** A new connection has a new generation. A connection that is still the same ended the step for another reason. */
        @ParameterizedTest
        @ValueSource(longs = {0L, 1L})
        void shouldEndTheRunWhenNoNewTokenExplainsTheEnd(long lifecycleGeneration) {
            SyncTarget first = target(1L, "acme/first");
            SyncTarget second = target(2L, "acme/second");
            stubSession("", List.of(first, second));
            when(dataSyncService.syncSyncTarget(first)).thenAnswer(ignored -> {
                connection = new ConnectionFencingToken(
                        CONNECTION_ID, IntegrationKind.GITHUB, lifecycleGeneration, lifecycleGeneration);
                throw new ConnectionEndedException(WORKSPACE_ID);
            });

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(dataSyncService).syncSyncTarget(first);
            verify(dataSyncService, never()).syncSyncTarget(second);
            verify(handle).reportCancelled();
        }

        @Test
        void shouldSkipTheRepositoryItWasWaitingForWhenTheCancelEndsTheRateLimitWait() throws Exception {
            SyncTarget only = target(1L, "acme/only");
            stubSession("", List.of(only));
            when(graphQlClientProvider.isRateLimitCritical(WORKSPACE_ID)).thenReturn(true);
            doAnswer(ignored -> {
                        requested.set(true);
                        return null;
                    })
                    .when(dataSyncService)
                    .waitForRateLimitReset(eq(WORKSPACE_ID), any());

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(dataSyncService, never()).syncSyncTarget(only);
            verify(handle, atLeastOnce()).reportCancelled();
        }
    }
}
