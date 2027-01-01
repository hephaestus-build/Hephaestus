package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitHubScopeSyncTest extends BaseUnitTest {

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private SyncContextProvider syncContextProvider;

    @Mock
    private InstallationRepositoryMonitors repositoryMonitors;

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
    private GitHubHeadCheckRunsReread headCheckRunsReread;

    private GitHubScopeSync scopeSync;

    private ConnectionFencingToken connection =
            new ConnectionFencingToken(CONNECTION_ID, IntegrationKind.GITHUB, 0L, 0L);

    @BeforeEach
    void setUp() {
        lenient()
                .when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(
                        WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
                .thenReturn(true);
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
        // Skip the sub-issue/dependency gate — irrelevant to job-recording behavior, avoids stubbing
        // subIssueSyncService/issueDependencySyncService for every test.
        lenient().when(graphQlClientProvider.isRateLimitCritical(WORKSPACE_ID)).thenReturn(true);
        lenient().when(syncContextProvider.wrapWithContext(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private static SyncSession session() {
        // Blank accountLogin -> syncTeams short-circuits without needing
        // teamSyncService/organizationRepository stubs.
        return new SyncSession(
                WORKSPACE_ID,
                "acme-workspace",
                "Acme",
                "",
                100L,
                null,
                List.of(),
                new SyncContext(WORKSPACE_ID, "acme-workspace", "Acme", 100L),
                CONNECTION_ID);
    }

    @Test
    void shouldDiscoverInstallationRepositoriesBeforeTheirFirstRead() {
        when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(session()));
        var handle = mock(SyncExecutionHandle.class);

        scopeSync.syncNewConnection(WORKSPACE_ID, handle);

        var order = inOrder(repositoryMonitors, dataSyncService);
        order.verify(repositoryMonitors)
                .ensureAllInstallationRepositoriesCovered(WORKSPACE_ID, CONNECTION_ID, 100L, null, true);
        order.verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
    }

    @Test
    void shouldReadTheCurrentSelectionWhenAnInstallationEventOvertakesDiscovery() {
        when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITHUB))
                .thenReturn(Optional.of(session()));
        when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
                .thenReturn(false);
        var handle = mock(SyncExecutionHandle.class);

        scopeSync.syncNewConnection(WORKSPACE_ID, handle);

        verify(handle).reportWarnings(any(SyncProgress.class));
        verify(dataSyncService).syncAllRepositories(WORKSPACE_ID, handle);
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
                            new SyncContext(WORKSPACE_ID, "acme-workspace", "Acme", 100L),
                            CONNECTION_ID)));
        }

        private static SyncTarget target(long id, String repositoryNameWithOwner) {
            return SyncTargetTestBuilder.syncTarget()
                    .id(id)
                    .scopeId(WORKSPACE_ID)
                    .repositoryNameWithOwner(repositoryNameWithOwner)
                    .build();
        }

        @Test
        void shouldCancelWhenAnotherConnectionReplacesTheInstallationDuringDiscovery() {
            SyncTarget added = target(2L, "acme/added");
            var replacement = new SyncSession(
                    WORKSPACE_ID,
                    "acme-workspace",
                    "Acme",
                    "",
                    101L,
                    null,
                    List.of(added),
                    new SyncContext(WORKSPACE_ID, "acme-workspace", "Acme", 101L),
                    CONNECTION_ID + 1);
            when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(Optional.of(session()))
                    .thenReturn(Optional.of(replacement));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(
                            WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
                    .thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(handle).reportCancelled();
            verify(dataSyncService, never()).syncSyncTarget(added);
        }

        @Test
        void shouldSyncTheRepositoriesThatTheInstallationHasAfterTheComparison() {
            SyncTarget lost = target(1L, "acme/lost");
            SyncTarget added = target(2L, "acme/added");
            stubSession("", List.of(lost));
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(
                            WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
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
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(
                            WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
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
            when(repositoryMonitors.ensureAllInstallationRepositoriesCovered(
                            WORKSPACE_ID, CONNECTION_ID, 100L, null, true))
                    .thenThrow(new CannotAcquireLockException("workspace"));
            when(dataSyncService.syncSyncTarget(known)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(handle).reportWarnings(any(SyncProgress.class));
            verify(dataSyncService).syncSyncTarget(known);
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
        void shouldContinueWithRepositoriesWhenGitHubDeniesOnlyTheIssueTypeQuery() {
            SyncTarget repository = target(1L, "acme/web");
            stubSession("acme", List.of(repository));
            when(issueTypeSyncService.syncIssueTypesForScope(WORKSPACE_ID))
                    .thenThrow(
                            WebClientResponseException.create(403, "Forbidden", HttpHeaders.EMPTY, new byte[0], null));
            when(dataSyncService.syncSyncTarget(repository)).thenReturn(true);

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.INITIAL);

            verify(handle).reportWarnings();
            verify(dataSyncService).syncSyncTarget(repository);
            verify(teamSyncService).syncTeamsForOrganization(WORKSPACE_ID, "acme");
            verify(handle, never()).reportCancelled();
        }

        /** A list that is not whole can miss the teams of the workspace, so the sync does not count as finished. */
        @Test
        void shouldRecordTheTeamSyncOnlyWhenGitHubListedEveryTeam() {
            when(syncTargetProvider.beginListing(WORKSPACE_ID, IntegrationKind.GITHUB))
                    .thenReturn(connection);
            stubSession("acme", List.of());
            when(deletionSweepService.sweepScope(WORKSPACE_ID, handle))
                    .thenReturn(new GitHubDeletionSweepService.SweepOutcome(0, 0, false, 0));
            when(teamSyncService.syncTeamsForOrganization(WORKSPACE_ID, "acme"))
                    .thenReturn(OptionalInt.empty(), OptionalInt.of(0));

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
            verify(syncTargetProvider, never())
                    .updateScopeSyncTimestamp(anyLong(), any(), eq(WorkspaceSyncStates.Part.TEAMS), any());

            scopeSync.syncWorkspaceNow(WORKSPACE_ID, handle, SyncJobType.RECONCILIATION);
            verify(syncTargetProvider)
                    .updateScopeSyncTimestamp(
                            eq(WORKSPACE_ID), eq(connection), eq(WorkspaceSyncStates.Part.TEAMS), any());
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
