package de.tum.cit.aet.hephaestus.integration.scm.github.sync;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionQueries;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.github.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.integration.scm.github.common.RateLimitTracker;
import de.tum.cit.aet.hephaestus.integration.scm.github.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.integration.scm.github.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.github.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.github.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.SyncStatistics;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.SyncContextProvider.SyncContext;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

class GitHubDataSyncSchedulerTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private SyncContextProvider syncContextProvider;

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
    private RateLimitTracker rateLimitTracker;

    @Mock
    private ConnectionQueries connectionQueries;

    @Mock
    private SyncJobService syncJobService;

    @Mock
    private GitHubHeadCheckRunsReread headCheckRunsReread;

    private GitHubScopeSync scopeSync;

    private GitHubDataSyncScheduler scheduler;

    @BeforeEach
    void setUp() {
        // The fan-out starts no workspace sync once the job service is stopping.
        lenient().when(syncJobService.isRunning()).thenReturn(true);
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
                dataSyncService,
                deletionSweepService,
                subIssueSyncService,
                issueTypeSyncService,
                issueDependencySyncService,
                teamSyncService,
                rateLimitTracker,
                headCheckRunsReread);
        scheduler = new GitHubDataSyncScheduler(
                syncTargetProvider,
                properties,
                Runnable::run, // synchronous executor — deterministic assertions, no timing flakiness
                connectionQueries,
                syncJobService,
                scopeSync);

        lenient().when(syncTargetProvider.getSyncStatistics()).thenReturn(new SyncStatistics(1, 0, 0, 1, false));
        // Skip the sub-issue/dependency gate — irrelevant to job-recording behavior, avoids stubbing
        // subIssueSyncService/issueDependencySyncService for every test.
        lenient().when(rateLimitTracker.isCritical(WORKSPACE_ID)).thenReturn(true);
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

    private static Connection activeGithubConnection() {
        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        Connection connection = new Connection(
                workspace,
                IntegrationKind.GITHUB,
                "100",
                new ConnectionConfig.GitHubAppConfig(100L, "acme", null, Set.of()));
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        ReflectionTestUtils.setField(connection, "id", CONNECTION_ID);
        return connection;
    }

    @Nested
    class RecordsJob {

        @Test
        void activeConnectionPresent_recordsReconciliationScheduledJobAndRunsBody() {
            when(connectionQueries.findActive(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenAnswer(ignored -> Optional.of(snapshotFixture(activeGithubConnection())));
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
            when(connectionQueries.findActive(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenAnswer(ignored -> Optional.of(snapshotFixture(activeGithubConnection())));
            when(syncTargetProvider.getSyncSessions(IntegrationKind.GITHUB)).thenReturn(List.of(session()));

            SyncJob activeJob = new SyncJob(
                    new Workspace(),
                    activeGithubConnection(),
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
            when(connectionQueries.findActive(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.empty());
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
            lenient().when(rateLimitTracker.isCritical(WORKSPACE_ID)).thenReturn(false);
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
            lenient().when(rateLimitTracker.isCritical(WORKSPACE_ID)).thenReturn(false);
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

        @Test
        void shouldRecordTheCancelAndSkipTheSweepWhenItArrivesDuringTheTeams() {
            stubSession("acme", List.of());
            when(teamSyncService.syncTeamsForOrganization(WORKSPACE_ID, "acme")).thenAnswer(ignored -> {
                requested.set(true);
                return 0;
            });

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);

            verify(subIssueSyncService, never()).syncSubIssuesForScope(anyLong());
            verify(deletionSweepService, never()).sweepScope(anyLong(), any());
            verify(handle, atLeastOnce()).reportCancelled();
        }

        @Test
        void shouldSkipTheRepositoryItWasWaitingForWhenTheCancelEndsTheRateLimitWait() throws Exception {
            SyncTarget only = target(1L, "acme/only");
            stubSession("", List.of(only));
            when(rateLimitTracker.isCritical(WORKSPACE_ID)).thenReturn(true);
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

    private static ConnectionQueries.ConnectionSnapshot snapshotFixture(Connection connection) {
        return new ConnectionQueries.ConnectionSnapshot(
                connection.getId(), connection.getVersion(), connection.getConfig());
    }
}
