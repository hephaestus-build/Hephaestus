package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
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
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.commit.GitLabCommitBackfillService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.commit.GitLabCommitMergeRequestLinker;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabProjectResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuetype.GitLabIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.label.GitLabLabelSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.GitLabMilestoneSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupMemberSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabSelectedMembershipProjection;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabSyncResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.collaborator.GitLabCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.subissue.GitLabSubIssueSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabRepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.spi.SyncProgress;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.work.sync.SyncJob;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobConflictException;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobHandle;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.work.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActorSelector;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReaderListing;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Tag("unit")
class GitLabDataSyncSchedulerTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final long WORKSPACE_ID = 1L;
    private static final long CONNECTION_ID = 10L;
    private static final long PROJECT_NATIVE_ID = 123L;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private SyncContextProvider syncContextProvider;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private SourceConnections sources;

    @Mock
    private SyncJobService syncJobService;

    @Mock
    private GitLabDeletionSweepService deletionSweepService;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    @Mock
    private GitLabRepositoryMonitors repositoryMonitors;

    @Mock
    private WorkspaceLookup workspaceLookup;

    @Mock
    private SyncJobHandle syncJobHandle;

    private final GitLabGraphQlClientProvider graphQlClientProvider = mock(GitLabGraphQlClientProvider.class);
    private final GitLabProjectSyncService projectSyncService = mock(GitLabProjectSyncService.class);
    private final ActivityLedgerRepair activityLedgerRepair = mock(ActivityLedgerRepair.class);

    // The sync services a test sets; every other one is null, so its phase no-ops and the run reaches the sweep.
    private @Nullable GitLabGroupSyncService groupSyncService;
    private @Nullable GitLabLabelSyncService labelSyncService;
    private @Nullable GitLabMilestoneSyncService milestoneSyncService;
    private @Nullable GitLabIssueSyncService issueSyncService;
    private @Nullable GitLabCommitBackfillService commitBackfillService;
    private @Nullable GitLabMergeRequestSyncService mergeRequestSyncService;
    private @Nullable GitLabCollaboratorSyncService collaboratorSyncService;
    private @Nullable GitLabGroupMemberSyncService groupMemberSyncService;
    private @Nullable GitLabIssueTypeSyncService issueTypeSyncService;
    private @Nullable GitLabCommitMergeRequestLinker mergeRequestLinker;
    private @Nullable GitLabSubIssueSyncService subIssueSyncService;
    private @Nullable GitLabTeamSyncService teamSyncService;
    private @Nullable GitLabSelectedMembershipProjection membershipProjection;

    private GitLabDataSyncScheduler scheduler;
    private SyncSession session;

    @BeforeEach
    void setUp() {
        // The handle's checkpoint is the code under test, over the stubbed request flag.
        lenient().doCallRealMethod().when(syncJobHandle).stopsHere();
        // The fan-out starts no workspace sync once the job service is stopping.
        lenient().when(syncJobService.isRunning()).thenReturn(true);
        SyncSchedulerProperties syncProps = new SyncSchedulerProperties(
                true,
                7,
                "0 0 3 * * *",
                15,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of(), Set.of()));

        // A synchronous Executor so CompletableFuture.runAsync completes inline — no thread races
        // to coordinate in assertions.
        Executor synchronousExecutor = Runnable::run;

        scheduler = new GitLabDataSyncScheduler(
                syncTargetProvider, syncProps, synchronousExecutor, sources, syncJobService, scopeSync());

        lenient().when(syncTargetProvider.isScopeActiveForSync(anyLong())).thenReturn(true);

        session = new SyncSession(
                WORKSPACE_ID,
                "my-workspace",
                "My Workspace",
                "my-group",
                null,
                "https://gitlab.com",
                List.of(),
                new SyncContextProvider.SyncContext(WORKSPACE_ID, "my-workspace", "My Workspace", null));
        lenient()
                .when(syncTargetProvider.getSyncSessions(IntegrationKind.GITLAB))
                .thenReturn(List.of(session));
        lenient()
                .when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(session));
    }

    @Test
    void shouldLeaveTrackedFailureLoggingToTheJobBoundary() {
        var failure = new IllegalStateException("synthetic sync failure");
        when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenThrow(failure);
        // The package logger hears both beans, so a log-and-rethrow in GitLabRepositorySync fails this test too.
        Logger logger = (Logger) LoggerFactory.getLogger(GitLabScopeSync.class.getPackageName());
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThatThrownBy(() -> scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL))
                    // The job records the exception's own message, so the cause reaches it unwrapped.
                    .isSameAs(failure);
            assertThat(appender.list).noneMatch(event -> event.getThrowableProxy() != null);
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void shouldRecordJobWhenActiveConnectionExists() {
        when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(CONNECTION_ID, 1L, "https://gitlab.com")));

        scheduler.syncDataCron();

        ArgumentCaptor<SyncJobRequest> requestCaptor = ArgumentCaptor.forClass(SyncJobRequest.class);
        verify(syncJobService).run(requestCaptor.capture(), any());
        SyncJobRequest request = requestCaptor.getValue();
        assertThat(request.workspaceId()).isEqualTo(WORKSPACE_ID);
        assertThat(request.connectionId()).isEqualTo(CONNECTION_ID);
        assertThat(request.kind()).isEqualTo(IntegrationKind.GITLAB);
        assertThat(request.type()).isEqualTo(SyncJobType.RECONCILIATION);
        assertThat(request.trigger()).isEqualTo(SyncJobTrigger.SCHEDULED);
    }

    @Test
    void shouldRunBodyThroughJobTemplate() {
        when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(CONNECTION_ID, 1L, "https://gitlab.com")));
        doAnswer(inv -> {
                    Consumer<SyncJobHandle> body = inv.getArgument(1);
                    body.accept(syncJobHandle);
                    return null;
                })
                .when(syncJobService)
                .run(any(), any());
        when(deletionSweepService.sweepScope(WORKSPACE_ID, syncJobHandle))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));

        scheduler.syncDataCron();

        verify(deletionSweepService).sweepScope(WORKSPACE_ID, syncJobHandle);
        verify(syncContextProvider).setContext(any());
        verify(syncContextProvider).clearContext();
    }

    @Test
    void shouldSkipSyncWhenConnectionDisappearsAfterEnumeration() {
        when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITLAB)).thenReturn(Optional.empty());

        scheduler.syncDataCron();

        var order = inOrder(syncTargetProvider, sources);
        order.verify(syncTargetProvider).getSyncSessions(IntegrationKind.GITLAB);
        order.verify(sources).findActive(WORKSPACE_ID, IntegrationKind.GITLAB);
        verify(syncJobService, never()).run(any(), any());
        verifyNoInteractions(syncContextProvider, organizationLinkService, deletionSweepService);
    }

    @Test
    void shouldSkipScopeOnJobConflictWithoutFailingCron() {
        when(sources.findActive(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(gitLab(CONNECTION_ID, 1L, "https://gitlab.com")));
        doThrow(new SyncJobConflictException(existingActiveJob()))
                .when(syncJobService)
                .run(any(), any());

        assertThatCode(() -> scheduler.syncDataCron()).doesNotThrowAnyException();

        verify(syncContextProvider, never()).setContext(any());
    }

    @Test
    void shouldRunDeletionSweepLastOnReconciliation() {
        // With every sync service absent, the scope sync runs to completion and ends with the sweep. A
        // RECONCILIATION job must invoke it — this is the whole point of the type on GitLab.
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        when(deletionSweepService.sweepScope(eq(WORKSPACE_ID), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(deletionSweepService).sweepScope(eq(WORKSPACE_ID), eq(syncJobHandle));
    }

    @Test
    void shouldNotRunDeletionSweepOnInitial() {
        // INITIAL populates a fresh mirror; there is nothing stale in it and every not-yet-fetched row
        // would look deleted. It must skip the sweep entirely — otherwise a manual INITIAL on a mature
        // connection would mass-tombstone.
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(deletionSweepService, never()).sweepScope(any(), any());
    }

    @Test
    void shouldReportWarningsWhenSweepCouldNotVerifyEveryProject() {
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        when(deletionSweepService.sweepScope(eq(WORKSPACE_ID), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, true, 0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verifyWarning(SyncPhase.SWEEP, "Deletion sweep did not complete.");
    }

    @Test
    void shouldNotRunDeletionSweepWhenCancelledDuringRepositoryPhase() {
        // A cancel observed during the repo phase skips the remaining phases, the sweep included.
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        when(syncJobHandle.isCancellationRequested()).thenReturn(true);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(deletionSweepService, never()).sweepScope(any(), any());
        // The checkpoint before the post-repository phases consumed the cancel; the later ones skip without a
        // second report.
        verify(syncJobHandle).reportCancelled();
    }

    /** The member projection consumed the cancel, so the sweep after it is skipped and the cancel reported once. */
    @Test
    void shouldReportOneCancelWhenTheProjectionConsumesItBeforeTheSweep() {
        var teamSync = mock(GitLabTeamSyncService.class);
        var projection = mock(GitLabSelectedMembershipProjection.class);
        teamSyncService = teamSync;
        membershipProjection = projection;
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        var cancelled = new AtomicBoolean();
        lenient().when(syncJobHandle.isCancellationRequested()).thenAnswer(invocation -> cancelled.get());
        when(teamSync.syncTeamsForGroup(eq(WORKSPACE_ID), any())).thenAnswer(invocation -> {
            cancelled.set(true);
            return new GitLabTeamSyncService.Result(0, true);
        });

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(projection, never()).project(anyLong());
        verify(deletionSweepService, never()).sweepScope(any(), any());
        verify(syncJobHandle).reportCancelled();
    }

    /** A cancel that arrives after the last checkpoint stops nothing: the finished work is not reported cancelled. */
    @Test
    void shouldNotReportCancelledWhenTheCancelArrivesAfterTheLastCheckpoint() {
        var projection = mock(GitLabSelectedMembershipProjection.class);
        membershipProjection = projection;
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        var cancelled = new AtomicBoolean();
        lenient().when(syncJobHandle.isCancellationRequested()).thenAnswer(invocation -> cancelled.get());
        when(projection.project(WORKSPACE_ID)).thenAnswer(invocation -> {
            cancelled.set(true);
            return GitLabSelectedMembershipProjection.Outcome.APPLIED;
        });

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(projection).project(WORKSPACE_ID);
        verify(syncJobHandle, never()).reportCancelled();
    }

    @Test
    void shouldProjectSelectedMembersAfterTheTeamsAndWarnWhenNothingChanged() {
        var teamSync = mock(GitLabTeamSyncService.class);
        var projection = mock(GitLabSelectedMembershipProjection.class);
        teamSyncService = teamSync;
        membershipProjection = projection;
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        when(teamSync.syncTeamsForGroup(eq(WORKSPACE_ID), any())).thenReturn(new GitLabTeamSyncService.Result(0, true));
        when(projection.project(WORKSPACE_ID)).thenReturn(GitLabSelectedMembershipProjection.Outcome.STALE);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        InOrder order = inOrder(teamSync, projection);
        order.verify(teamSync).syncTeamsForGroup(eq(WORKSPACE_ID), any());
        order.verify(projection).project(WORKSPACE_ID);
        verifyWarning(SyncPhase.ORGANIZATION, "Member projection did not complete.");
    }

    @Test
    void shouldNotProjectSelectedMembersWhenCancelledDuringRepositoryPhase() {
        var projection = mock(GitLabSelectedMembershipProjection.class);
        membershipProjection = projection;
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        when(syncJobHandle.isCancellationRequested()).thenReturn(true);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(projection, never()).project(anyLong());
    }

    @Test
    void shouldNotProjectSelectedMembersWhenCancelledDuringTeamPhase() {
        var teamSync = mock(GitLabTeamSyncService.class);
        var projection = mock(GitLabSelectedMembershipProjection.class);
        teamSyncService = teamSync;
        membershipProjection = projection;
        lenient()
                .when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID))
                .thenReturn(List.of());
        var cancelled = new AtomicBoolean();
        when(syncJobHandle.isCancellationRequested()).thenAnswer(invocation -> cancelled.get());
        when(teamSync.syncTeamsForGroup(eq(WORKSPACE_ID), any())).thenAnswer(invocation -> {
            cancelled.set(true);
            return new GitLabTeamSyncService.Result(0, true);
        });

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(projection, never()).project(anyLong());
    }

    @Test
    void shouldCallNoProjectServiceOnceTheProviderRefusedTheCredential() {
        var issueSync = mock(GitLabIssueSyncService.class);
        var subIssueSync = mock(GitLabSubIssueSyncService.class);
        issueSyncService = issueSync;
        subIssueSyncService = subIssueSync;
        prepareProject();
        // The first refused call of this run closed the gate before the repository phase.
        when(syncTargetProvider.isScopeActiveForSync(WORKSPACE_ID)).thenReturn(false);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verifyNoInteractions(issueSync, subIssueSync, deletionSweepService);
        verifyWarning(SyncPhase.CONNECTION, "Sync eligibility check did not complete.");
    }

    @Test
    void shouldHoldTheWatermarkWhenIssuesStopAtThePageCapAndReadTheRestInTheNextRun() {
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        Repository project = prepareProject();
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), isNull(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(30_000), "cursor-at-cap"));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        var opened = ArgumentCaptor.forClass(RecentWindow.class);
        verify(syncTargetProvider).updateRecentWindow(eq(77L), eq(SyncCursorKind.ISSUE), opened.capture());
        assertThat(opened.getValue().resumeCursor()).isEqualTo("cursor-at-cap");
        Instant windowStart = opened.getValue().startedAt();

        when(syncTargetProvider.findSyncTargetById(77L))
                .thenReturn(Optional.of(SyncTargetTestBuilder.syncTarget()
                        .id(77L)
                        .issueRecentWindow(opened.getValue())
                        .build()));
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), eq("cursor-at-cap"), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(4_000), null));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider).updateRecentWindow(77L, SyncCursorKind.ISSUE, null);
        verify(repositoryRepository).updateLastSyncAt(99L, windowStart);
    }

    @Test
    void shouldRecordIncompleteProjectSyncAndClearAfterRecovery() {
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        Repository project = prepareProject();
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(
                        new RecentSyncResult(SyncResult.abortedError(1), null),
                        new RecentSyncResult(SyncResult.completed(2), null));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, "Issue sync: ABORTED_ERROR");

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, null);
    }

    @Test
    void shouldShowARefusedGitAccessBeforeAnErrorThatTheNextSyncCanClear() {
        var issueSync = mock(GitLabIssueSyncService.class);
        var backfill = mock(GitLabCommitBackfillService.class);
        issueSyncService = issueSync;
        commitBackfillService = backfill;
        Repository project = prepareProject();
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(1), null));
        when(backfill.backfillCommits(eq(WORKSPACE_ID), eq(project), any()))
                .thenThrow(GitFetchFailures.refused(GitRefusal.Reason.GIT_PERMISSION), GitFetchFailures.outage());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider)
                .updateSyncError(
                        77L,
                        SyncPass.RECENT,
                        "Could not fetch commits: this connection can use the API but not Git. Check the scope"
                                + " \"read_repository\" and the role of the token in the project");

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, "Issue sync: ABORTED_ERROR");
    }

    @Test
    void shouldNotClearAnIssueErrorWhenTheLaterSubIssuePhaseSucceeds() {
        var issueSync = mock(GitLabIssueSyncService.class);
        var subIssueSync = mock(GitLabSubIssueSyncService.class);
        issueSyncService = issueSync;
        subIssueSyncService = subIssueSync;
        Repository project = prepareProject();
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(1), null));
        when(subIssueSync.syncSubIssuesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, "Issue sync: ABORTED_ERROR");
    }

    @Test
    void shouldClearAProjectErrorAfterTheFailedPostPhaseRecovers() {
        var subIssueSync = mock(GitLabSubIssueSyncService.class);
        subIssueSyncService = subIssueSync;
        Repository project = prepareProject();
        when(subIssueSync.syncSubIssuesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.abortedError(0), SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, "Sub-issue sync: ABORTED_ERROR");

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, null);
    }

    @Test
    void shouldNotAdvanceRepositoryCooldownAfterAuthorityIsWithdrawnAtTheIssueWatermark() {
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        Repository stopped = prepareProject();
        var originalRead = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, stopped, 77L);
        Repository sibling = new Repository();
        sibling.setId(100L);
        sibling.setNativeId(124L);
        sibling.setNameWithOwner("course/sibling");
        sibling.setProviderId(stopped.getProviderId());
        GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, sibling, 78L);
        var siblingTarget = SyncTargetTestBuilder.syncTarget()
                .id(78L)
                .nativeId(sibling.getNativeId())
                .scopeId(WORKSPACE_ID)
                .repositoryNameWithOwner(sibling.getNameWithOwner())
                .build();
        when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(stopped, sibling));
        when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID))
                .thenReturn(List.of(session.syncTargets().getFirst(), siblingTarget));
        var siblingMetadata = mock(GitLabProjectResponse.class);
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, sibling.getNativeId()))
                .thenReturn(Optional.of(siblingMetadata));
        when(projectSyncService.persistProject(eq(siblingMetadata), eq(1L), any()))
                .thenReturn(Optional.of(sibling));
        when(issueSync.syncIssues(eq(WORKSPACE_ID), any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        lenient()
                .doAnswer(invocation -> {
                    doReturn(false).when(projectAdmission).hold(originalRead);
                    return null;
                })
                .when(syncTargetProvider)
                .updateSyncTimestamp(eq(77L), eq(SyncType.ISSUES), any());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(repositoryRepository).updateLastSyncAt(eq(100L), any());
        verify(syncTargetProvider).updateSyncTimestamp(eq(78L), eq(SyncType.FULL_REPOSITORY), any());
        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
        verify(syncJobHandle, never()).reportWarnings();
    }

    @Test
    void shouldNotMarkAProjectFreshWhenNoSyncServiceRuns() {
        prepareProject();

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        verify(syncTargetProvider, never()).updateSyncError(eq(77L), eq(SyncPass.RECENT), isNull());
    }

    @Test
    void shouldNotAdvanceLabelWatermarkWhenProjectLabelSyncAborts() {
        var labelSync = mock(GitLabLabelSyncService.class);
        labelSyncService = labelSync;
        Repository project = prepareProject();
        when(labelSync.syncLabelsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.abortedError(0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider).updateSyncError(77L, SyncPass.RECENT, "Label sync: ABORTED_ERROR");
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.LABELS), any());
    }

    /** A group with one project that GitLab hides never has a complete listing. */
    @ParameterizedTest
    @EnumSource(GitLabSyncResult.Status.class)
    void shouldLinkTheOrganizationAndMonitorTheProjectsThatADiscoveryFound(GitLabSyncResult.Status status) {
        var workspace = new Workspace();
        var found = new Repository();
        var groupSync = mock(GitLabGroupSyncService.class);
        groupSyncService = groupSync;
        when(groupSync.syncGroupProjects(WORKSPACE_ID, "my-group", "https://gitlab.com"))
                .thenReturn(new GitLabSyncResult(status, List.of(found), 1, 0, 0, 0));
        when(workspaceLookup.find(WORKSPACE_ID)).thenReturn(Optional.of(workspace));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(organizationLinkService).link(workspace);
        verify(repositoryMonitors).monitorAllowed(workspace, List.of(found));
        verify(syncJobHandle, times(status == GitLabSyncResult.Status.COMPLETED ? 0 : 1))
                .reportWarnings(any());
    }

    @Test
    void shouldPreserveWorkAndMonitorWhenProjectIsNoLongerAccessible() {
        prepareProject();
        var groupSync = mock(GitLabGroupSyncService.class);
        groupSyncService = groupSync;
        when(groupSync.syncGroupProjects(WORKSPACE_ID, "my-group", "https://gitlab.com"))
                .thenReturn(GitLabSyncResult.completed(List.of(), 1, 0, 0));
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenReturn(Optional.empty());
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).recordRepositoryLoss(any());
        verify(repositoryRepository, never()).delete(any());
        verify(syncTargetProvider, never()).removeSyncTarget(any());
    }

    @Test
    void shouldStopPublicationWhenMetadataFetchReportsAccessLoss() {
        prepareProject();
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenThrow(new RepositoryNotFoundOnGitProviderException("course/project"));
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).recordRepositoryLoss(any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404})
    void shouldKeepAProjectWhenGitLabRefusesTheWholeRequest(int status) {
        prepareProject();
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenThrow(WebClientResponseException.create(status, "refused", HttpHeaders.EMPTY, new byte[0], null));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, never()).recordRepositoryLoss(any());
        verify(syncTargetProvider).updateSyncError(eq(77L), any(), eq("Repository metadata sync failed"));
    }

    @Test
    void shouldSkipAllProjectRequestsAfterMetadataFailure() {
        prepareProject();
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        var subIssues = mock(GitLabSubIssueSyncService.class);
        mergeRequestLinker = linker;
        subIssueSyncService = subIssues;
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenReturn(Optional.empty());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(linker, never()).linkCommits(any(), any(), any(), any());
        verify(subIssues, never()).syncSubIssuesForRepository(any(), any(), any());
        verify(syncTargetProvider).recordRepositoryLoss(any());
    }

    @Test
    void shouldSkipMetadataAndCommitFetchWhenRecheckIsNotDue() {
        prepareProject();
        when(syncTargetProvider.deferUnavailableRepository(WORKSPACE_ID, 77L)).thenReturn(true);
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(projectSyncService, never()).fetchProjectById(anyLong(), anyLong());
    }

    @Test
    void shouldResumeProjectSyncWhenMetadataSucceeds() {
        var project = prepareProject();
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        var subIssues = mock(GitLabSubIssueSyncService.class);
        mergeRequestLinker = linker;
        subIssueSyncService = subIssues;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), eq(null), any())).thenReturn(SyncResult.completed(1));
        when(subIssues.syncSubIssuesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(linker).linkCommits(eq(WORKSPACE_ID), eq(project), eq(null), any());
        verify(subIssues).syncSubIssuesForRepository(eq(WORKSPACE_ID), eq(project), any());
    }

    /** A deletion delivery whose public check failed leaves its monitor unavailable, so scheduled sync owns it. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecheckAnUnavailableMonitorUntilGitLabReportsTheProjectAgain(boolean notFound) {
        var project = prepareProject();
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), isNull(), any())).thenReturn(SyncResult.completed(1));
        var lost = new ReadersRead(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L, 1L, Instant.EPOCH, null);
        var fresh = new ReadersRead(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L, 2L, Instant.EPOCH, null);
        when(syncTargetProvider.beginReadersProof(eq(WORKSPACE_ID), eq(77L), eq(PROJECT_NATIVE_ID), anyLong()))
                .thenReturn(lost, fresh);
        when(syncTargetProvider.isRepositoryUnavailable(WORKSPACE_ID, 77L)).thenReturn(true);
        var metadata = mock(GitLabProjectResponse.class);
        var fetch = when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID));
        fetch = notFound
                ? fetch.thenThrow(new RepositoryNotFoundOnGitProviderException("course/project"))
                : fetch.thenReturn(Optional.empty());
        fetch.thenReturn(Optional.of(metadata));
        when(projectSyncService.persistProject(metadata, 1L, fresh)).thenReturn(Optional.of(project));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider).recordRepositoryLoss(lost);
        verify(projectSyncService).recheckPublicAccess(any(), eq(lost));
        verify(linker, never()).linkCommits(any(), any(), any(), any());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(projectSyncService).persistProject(metadata, 1L, fresh);
        verify(linker).linkCommits(eq(WORKSPACE_ID), eq(project), isNull(), any());
        verify(syncTargetProvider, times(1)).recordRepositoryLoss(any());
        verify(projectSyncService, times(1)).recheckPublicAccess(any(), any());
    }

    /** An INITIAL sync links every merge request, so a commit stored after its merge request was read still links. */
    @Test
    void shouldLinkEveryMergeRequestOnAnInitialSyncOfAnAlreadySyncedProject() {
        var project = prepareProject();
        project.setLastSyncAt(Instant.parse("2026-11-01T10:00:00Z"));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), isNull(), any())).thenReturn(SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(linker).linkCommits(eq(WORKSPACE_ID), eq(project), isNull(), any());
    }

    @Test
    void shouldLinkTheMergeRequestsSinceTheWatermarkAndThenTheUnlinkedOnesOnAReconciliation() {
        var project = prepareProject();
        project.setLastSyncAt(Instant.parse("2026-11-01T10:00:00Z"));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        OffsetDateTime cutoff = OffsetDateTime.parse("2026-11-01T09:55:00Z");
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), eq(cutoff), any()))
                .thenReturn(SyncResult.completed(1));
        when(linker.linkUnlinkedAuthors(eq(WORKSPACE_ID), eq(project), eq(cutoff), any()))
                .thenReturn(SyncResult.completed(0));
        when(deletionSweepService.sweepScope(eq(WORKSPACE_ID), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        var order = inOrder(linker);
        order.verify(linker).linkCommits(eq(WORKSPACE_ID), eq(project), eq(cutoff), any());
        order.verify(linker).linkUnlinkedAuthors(eq(WORKSPACE_ID), eq(project), eq(cutoff), any());
    }

    /** The second read selects by what is stored, so only the first read needs the watermark to read again. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldHoldTheWatermarkOnlyForAMergeRequestThatTheFirstReadSkipped(boolean first) {
        var project = prepareProject();
        project.setLastSyncAt(Instant.parse("2026-11-01T10:00:00Z"));
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        var skipped = SyncResult.completedWithWarnings(1);
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), any(), any()))
                .thenReturn(first ? skipped : SyncResult.completed(1));
        when(linker.linkUnlinkedAuthors(eq(WORKSPACE_ID), eq(project), any(), any()))
                .thenReturn(first ? SyncResult.completed(0) : skipped);
        when(deletionSweepService.sweepScope(eq(WORKSPACE_ID), any()))
                .thenReturn(new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(linker).linkUnlinkedAuthors(eq(WORKSPACE_ID), eq(project), any(), any());
        verify(repositoryRepository, times(first ? 0 : 1)).updateLastSyncAt(eq(99L), any());
        verify(syncJobHandle)
                .reportWarnings(
                        argThat((SyncProgress detail) -> detail.currentStep().startsWith("Commit linking")));
    }

    /** The link pass reads the watermark, so a failed link pass leaves it for the next run to read again. */
    @ParameterizedTest
    @EnumSource(
            value = SyncResult.Status.class,
            names = {"COMPLETED"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldHoldTheWatermarkWhenTheLinkPassDoesNotComplete(SyncResult.Status linkStatus) {
        var project = prepareProject();
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), any(), any())).thenReturn(new SyncResult(linkStatus, 0));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
        verify(syncJobHandle)
                .reportWarnings(argThat((SyncProgress detail) -> detail.phase() == SyncPhase.REPOSITORIES
                        && detail.currentStep().startsWith("Commit linking")));
    }

    @Test
    void shouldHoldTheWatermarkWhenTheLinkPassThrows() {
        var project = prepareProject();
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), any(), any()))
                .thenThrow(new IllegalStateException("GraphQL timeout"));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
    }

    /** A cancel before the link pass skips it, so every repository read in this run keeps its watermark. */
    @Test
    void shouldHoldTheWatermarkWhenACancelSkipsTheLinkPass() {
        var project = prepareProject();
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        var cancelled = new AtomicBoolean();
        lenient().when(syncJobHandle.isCancellationRequested()).thenAnswer(invocation -> cancelled.get());
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenAnswer(invocation -> {
                    cancelled.set(true);
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(linker, never()).linkCommits(any(), any(), any(), any());
        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
        verify(syncJobHandle).reportCancelled();
    }

    @Test
    void shouldAdvanceTheWatermarkOnlyAfterTheLinkPassCompletes() {
        var project = prepareProject();
        var issueSync = mock(GitLabIssueSyncService.class);
        issueSyncService = issueSync;
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        var linker = mock(GitLabCommitMergeRequestLinker.class);
        mergeRequestLinker = linker;
        when(linker.linkCommits(eq(WORKSPACE_ID), eq(project), any(), any())).thenReturn(SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        var order = inOrder(linker, repositoryRepository, syncTargetProvider);
        order.verify(linker).linkCommits(eq(WORKSPACE_ID), eq(project), any(), any());
        order.verify(repositoryRepository).updateLastSyncAt(eq(99L), any());
        order.verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.FULL_REPOSITORY), any());
    }

    @Test
    void shouldNotStartRepositoryBackoffForTransientMetadataFailures() {
        prepareProject();
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenThrow(WebClientResponseException.create(
                        503, "Service Unavailable", HttpHeaders.EMPTY, new byte[0], null))
                .thenThrow(WebClientResponseException.create(
                        429, "Too Many Requests", HttpHeaders.EMPTY, new byte[0], null));
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider, never()).recordRepositoryLoss(any());
        verify(syncTargetProvider, times(2)).retryUnavailableRepository(WORKSPACE_ID, 77L);
    }

    @Test
    void shouldResolveRenamedProjectByStableId() {
        var project = prepareProject();
        project.setNativeId(123L);
        var metadata = mock(GitLabProjectResponse.class);
        when(projectSyncService.fetchProjectById(WORKSPACE_ID, 123L)).thenReturn(Optional.of(metadata));
        when(projectSyncService.persistProject(eq(metadata), eq(1L), any())).thenAnswer(invocation -> {
            project.setNameWithOwner("course/renamed");
            return Optional.of(project);
        });
        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider).reconcileSyncTargetIdentity(77L, 123L, "course/renamed");
        verify(repositoryRepository, never()).delete(any());
    }

    /** Issues and merge requests each resume from their own watermark; the project's waits for both. */
    @Test
    void shouldReadEachKindFromItsOwnWatermarkWhenTheKindsFinishInDifferentRuns() {
        var issueSync = mock(GitLabIssueSyncService.class);
        var mrSync = mock(GitLabMergeRequestSyncService.class);
        issueSyncService = issueSync;
        mergeRequestSyncService = mrSync;
        Instant projectWatermark = Instant.parse("2026-11-01T00:00:00Z");
        Repository project = prepareProject();
        project.setLastSyncAt(projectWatermark);
        when(issueSync.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(10), null));
        when(mrSync.syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), isNull(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(10_000), "mr-cursor"));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        // Issues finished, merge requests did not: the project's watermark holds, the issues' moves.
        var issuesRead = ArgumentCaptor.forClass(Instant.class);
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.ISSUES), issuesRead.capture());
        var mrWindow = ArgumentCaptor.forClass(RecentWindow.class);
        verify(syncTargetProvider).updateRecentWindow(eq(77L), eq(SyncCursorKind.PULL_REQUEST), mrWindow.capture());
        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());

        when(syncTargetProvider.findSyncTargetById(77L))
                .thenReturn(Optional.of(SyncTargetTestBuilder.syncTarget()
                        .id(77L)
                        .lastIssuesSyncedAt(issuesRead.getValue())
                        .pullRequestRecentWindow(mrWindow.getValue())
                        .build()));
        when(mrSync.syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), eq("mr-cursor"), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(2_000), null));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        // Each kind reads from its own watermark, so the issues do not read the project's backlog again.
        OffsetDateTime issuesAfter = issuesRead.getValue().minusSeconds(300).atOffset(ZoneOffset.UTC);
        OffsetDateTime mrsAfter = projectWatermark.minusSeconds(300).atOffset(ZoneOffset.UTC);
        verify(issueSync).syncIssues(eq(WORKSPACE_ID), eq(project), eq(issuesAfter), isNull(), any());
        verify(mrSync).syncMergeRequests(eq(WORKSPACE_ID), eq(project), eq(mrsAfter), eq("mr-cursor"), any());
        verify(repositoryRepository).updateLastSyncAt(99L, mrWindow.getValue().startedAt());
    }

    @Test
    void shouldSyncTheRosterOfTheConnectedOrganization() {
        var onConnectedInstance = new Organization();
        var memberSync = mock(GitLabGroupMemberSyncService.class);
        groupMemberSyncService = memberSync;
        when(memberSync.connectedOrganization(WORKSPACE_ID, "my-group")).thenReturn(Optional.of(onConnectedInstance));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(memberSync).syncGroupMemberships(WORKSPACE_ID, "my-group", onConnectedInstance);
    }

    /** A roster sync that could not finish ({@code -1}) warns; any count of members is a clean outcome. */
    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 2})
    void shouldWarnOnlyWhenTheRosterSyncCouldNotFinish(int members) {
        var organization = new Organization();
        var memberSync = mock(GitLabGroupMemberSyncService.class);
        groupMemberSyncService = memberSync;
        when(memberSync.connectedOrganization(WORKSPACE_ID, "my-group")).thenReturn(Optional.of(organization));
        when(memberSync.syncGroupMemberships(WORKSPACE_ID, "my-group", organization))
                .thenReturn(members);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        if (members < 0) verifyWarning(SyncPhase.ORGANIZATION, "Group membership sync did not complete.");
        else verify(syncJobHandle, never()).reportWarnings(any(SyncProgress.class));
    }

    @Test
    void shouldAskForTheGroupByThePathThatItHasNow() {
        var teams = mock(GitLabTeamSyncService.class);
        teamSyncService = teams;
        when(teams.refreshGroupPath(WORKSPACE_ID)).thenReturn(true);
        SyncSession renamed = new SyncSession(
                WORKSPACE_ID,
                "my-workspace",
                "My Workspace",
                "renamed-group",
                null,
                "https://gitlab.com",
                List.of(),
                session.syncContext());
        when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(session))
                .thenReturn(Optional.of(renamed));
        when(teams.syncTeamsForGroup(WORKSPACE_ID, "renamed-group"))
                .thenReturn(new GitLabTeamSyncService.Result(2, true));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(teams).refreshGroupPath(WORKSPACE_ID);
        verify(teams).syncTeamsForGroup(WORKSPACE_ID, "renamed-group");
        verify(teams, never()).syncTeamsForGroup(WORKSPACE_ID, "my-group");
        verify(syncJobHandle, never()).reportWarnings(any(SyncProgress.class));
    }

    /** Each phase compares the ID in its answer, so the stored path can stay until GitLab answers. */
    @Test
    void shouldWarnAndKeepTheStoredPathWhenGitLabDoesNotReportTheGroup() {
        var teams = mock(GitLabTeamSyncService.class);
        teamSyncService = teams;
        when(teams.refreshGroupPath(WORKSPACE_ID)).thenThrow(new IllegalStateException("Group unavailable"));
        when(teams.syncTeamsForGroup(WORKSPACE_ID, "my-group")).thenReturn(new GitLabTeamSyncService.Result(2, true));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(teams).syncTeamsForGroup(WORKSPACE_ID, "my-group");
        verifyWarning(SyncPhase.CONNECTION, "Connected group check did not complete.");
    }

    @Test
    void shouldStopWhenTheWorkspaceDoesNotSyncUnderTheNewPath() {
        var teams = mock(GitLabTeamSyncService.class);
        teamSyncService = teams;
        when(teams.refreshGroupPath(WORKSPACE_ID)).thenReturn(true);
        when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(session))
                .thenReturn(Optional.empty());

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(teams, never()).syncTeamsForGroup(anyLong(), any());
        verify(deletionSweepService, never()).sweepScope(any(), any());
        verifyWarning(SyncPhase.CONNECTION, "Sync eligibility check did not complete.");
    }

    @Test
    void shouldStopWhenTheConnectionEndsWhileGitLabReportsTheGroup() {
        var teams = mock(GitLabTeamSyncService.class);
        teamSyncService = teams;
        when(teams.refreshGroupPath(WORKSPACE_ID)).thenThrow(new ConnectionEndedException(WORKSPACE_ID));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.RECONCILIATION);

        verify(teams, never()).syncTeamsForGroup(anyLong(), any());
        verify(deletionSweepService, never()).sweepScope(any(), any());
        verifyWarning(SyncPhase.CONNECTION, "Sync eligibility check did not complete.");
    }

    /** An issue type failure warns, and the team phase after it still runs. */
    @Test
    void shouldWarnOnAnIssueTypeFailureAndStillSyncTheTeams() {
        var issueTypes = mock(GitLabIssueTypeSyncService.class);
        var teams = mock(GitLabTeamSyncService.class);
        issueTypeSyncService = issueTypes;
        teamSyncService = teams;
        when(issueTypes.syncIssueTypesForGroup(WORKSPACE_ID, "my-group"))
                .thenThrow(new IllegalStateException("Issue types unavailable"));
        when(teams.syncTeamsForGroup(WORKSPACE_ID, "my-group")).thenReturn(new GitLabTeamSyncService.Result(2, true));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(teams).syncTeamsForGroup(WORKSPACE_ID, "my-group");
        verifyWarning(SyncPhase.ISSUES, "Issue type sync did not complete.");
    }

    /** The place of the whole project stays, because one of its listings can miss what the renewal refused. */
    @Test
    void shouldRecordEachKindThatStartsAfterTheTokenWasRenewed() {
        var labels = mock(GitLabLabelSyncService.class);
        var milestones = mock(GitLabMilestoneSyncService.class);
        var issues = mock(GitLabIssueSyncService.class);
        var mergeRequests = mock(GitLabMergeRequestSyncService.class);
        labelSyncService = labels;
        milestoneSyncService = milestones;
        Repository project = prepareProject();
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        var renewed = new AtomicReference<GitLabProjectAdmission.ProjectRead>();
        when(labels.syncLabelsForRepository(WORKSPACE_ID, project, start)).thenAnswer(call -> {
            renewed.set(GitLabAdmissionTestFixtures.renew(projectAdmission, start));
            return SyncResult.completed(1);
        });
        when(milestones.syncMilestonesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        complete(project, issues, mergeRequests);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(milestones).syncMilestonesForRepository(WORKSPACE_ID, project, renewed.get());
        verify(issues).syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), eq(renewed.get()));
        verify(mergeRequests).syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), any(), eq(renewed.get()));
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.LABELS), any());
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.MILESTONES), any());
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.ISSUES), any());
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.PULL_REQUESTS), any());
        verify(repositoryRepository, never()).updateLastSyncAt(eq(99L), any());
    }

    /** An issue is stored without a milestone that the renewal refused, and the next sync does not read it again. */
    @Test
    void shouldListTheMilestonesAgainBeforeTheIssuesWhenTheTokenIsRenewedDuringThem() {
        var milestones = mock(GitLabMilestoneSyncService.class);
        var issues = mock(GitLabIssueSyncService.class);
        milestoneSyncService = milestones;
        Repository project = prepareProject();
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        var renewed = new AtomicReference<GitLabProjectAdmission.ProjectRead>();
        when(milestones.syncMilestonesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenAnswer(call -> {
                    if (renewed.get() == null) renewed.set(GitLabAdmissionTestFixtures.renew(projectAdmission, start));
                    return SyncResult.completed(1);
                });
        complete(project, issues, mock(GitLabMergeRequestSyncService.class));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        InOrder order = inOrder(milestones, issues);
        order.verify(milestones).syncMilestonesForRepository(WORKSPACE_ID, project, start);
        order.verify(milestones).syncMilestonesForRepository(WORKSPACE_ID, project, renewed.get());
        order.verify(issues).syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), eq(renewed.get()));
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.MILESTONES), any());
    }

    @Test
    void shouldSyncTheProjectWhenTheTokenIsRenewedWhileTheSyncWaitsForTheLimit() throws InterruptedException {
        var issues = mock(GitLabIssueSyncService.class);
        Repository project = prepareProject();
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        doAnswer(call -> {
                    var renewed = GitLabAdmissionTestFixtures.renew(projectAdmission, start);
                    when(projectAdmission.capture(eq(WORKSPACE_ID), eq(project), any()))
                            .thenReturn(Optional.of(renewed));
                    return null;
                })
                .when(graphQlClientProvider)
                .waitIfRateLimitLow(WORKSPACE_ID);
        complete(project, issues, mock(GitLabMergeRequestSyncService.class));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(issues).syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any());
        verify(repositoryRepository).updateLastSyncAt(eq(99L), any());
    }

    /** A page of the issues can be refused, so their place must not move. The merge requests start after the renewal. */
    @Test
    void shouldKeepThePlaceOfTheIssuesWhenTheTokenIsRenewedDuringThem() {
        var issues = mock(GitLabIssueSyncService.class);
        var mergeRequests = mock(GitLabMergeRequestSyncService.class);
        Repository project = prepareProject();
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        issueSyncService = issues;
        mergeRequestSyncService = mergeRequests;
        when(issues.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenAnswer(call -> {
                    GitLabAdmissionTestFixtures.renew(projectAdmission, start);
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });
        when(mergeRequests.syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.ISSUES), any());
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.PULL_REQUESTS), any());
    }

    private void complete(
            Repository project, GitLabIssueSyncService issues, GitLabMergeRequestSyncService mergeRequests) {
        issueSyncService = issues;
        mergeRequestSyncService = mergeRequests;
        when(issues.syncIssues(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
        when(mergeRequests.syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
    }

    /** The merge requests go on with the renewed token. What follows them must write with it too. */
    @Test
    void shouldWriteWithTheRenewedTokenAfterItWasRenewedDuringTheMergeRequests() throws InterruptedException {
        var mergeRequests = mock(GitLabMergeRequestSyncService.class);
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        var backfill = mock(GitLabCommitBackfillService.class);
        var subIssues = mock(GitLabSubIssueSyncService.class);
        mergeRequestSyncService = mergeRequests;
        collaboratorSyncService = collaborators;
        commitBackfillService = backfill;
        subIssueSyncService = subIssues;
        Repository project = prepareProject();
        project.setVisibility(Repository.Visibility.PRIVATE);
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        var renewed = new AtomicReference<GitLabProjectAdmission.ProjectRead>();
        when(mergeRequests.syncMergeRequests(eq(WORKSPACE_ID), eq(project), any(), any(), any()))
                .thenAnswer(invocation -> {
                    renewed.set(GitLabAdmissionTestFixtures.renew(projectAdmission, start));
                    return new RecentSyncResult(SyncResult.completed(1), null);
                });
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        var refused = new ReaderListing.NotListable();
        when(collaborators.listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID))
                .thenReturn(refused);
        when(backfill.backfillCommits(eq(WORKSPACE_ID), eq(project), any())).thenReturn(SyncResult.completed(1));
        when(subIssues.syncSubIssuesForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(77L), eq(SyncType.PULL_REQUESTS), any());
        verify(collaborators).syncCollaboratorsForRepository(WORKSPACE_ID, project, renewed.get());
        verify(syncTargetProvider).updateSyncTimestamp(eq(77L), eq(SyncType.COLLABORATORS), any());
        verify(syncTargetProvider).recordRepositoryReaders(any(), eq(refused));
        verify(backfill).backfillCommits(WORKSPACE_ID, project, renewed.get());
        verify(activityLedgerRepair).reconcileRepository(WORKSPACE_ID, 99L);
        verify(subIssues).syncSubIssuesForRepository(WORKSPACE_ID, project, renewed.get());
    }

    /**
     * The readers follow the collaborators: a collaborator that the mirror drops moves every monitor's proof on, so a
     * listing that began before would be discarded.
     */
    @Test
    void shouldRecordTheReadersOfAPrivateProjectAfterItsCollaborators() throws InterruptedException {
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        collaboratorSyncService = collaborators;
        Repository project = prepareProject();
        project.setVisibility(Repository.Visibility.PRIVATE);
        var listing = new ReaderListing.Listed(Set.of(21L, 22L));
        var metadata = new ReadersRead(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L, 1L, Instant.EPOCH, null);
        var readers = new ReadersRead(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L, 2L, Instant.EPOCH, null);
        when(syncTargetProvider.beginReadersProof(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L))
                .thenReturn(metadata, readers);
        when(projectSyncService.persistProject(any(), eq(1L), eq(metadata))).thenReturn(Optional.of(project));
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        when(collaborators.listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID))
                .thenReturn(listing);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        InOrder order = inOrder(collaborators, syncTargetProvider);
        order.verify(collaborators).syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any());
        order.verify(syncTargetProvider).beginReadersProof(WORKSPACE_ID, 77L, PROJECT_NATIVE_ID, 1L);
        order.verify(collaborators).listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID);
        order.verify(syncTargetProvider).recordRepositoryReaders(readers, listing);
        verify(syncTargetProvider, times(1)).recordRepositoryReaders(any(), any());
    }

    /** Without a proof, the monitor shows why it waits. A proof that stands ages out instead. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFinishTheProjectAndKeepAStandingProofWhenTheListingOfReadersStops(boolean proofStands)
            throws InterruptedException {
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        collaboratorSyncService = collaborators;
        Repository project = prepareProject();
        project.setVisibility(Repository.Visibility.PRIVATE);
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        var stopped = new ReaderListing.Stopped(ProofReason.RATE_LIMITED);
        when(collaborators.listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID))
                .thenReturn(stopped);
        when(syncTargetProvider.readersListingDue(eq(WORKSPACE_ID), eq(77L), any(), any()))
                .thenReturn(!proofStands);

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, times(proofStands ? 0 : 1)).recordRepositoryReaders(any(), eq(stopped));
        verify(repositoryRepository).updateLastSyncAt(eq(99L), any());
    }

    /** GitLab answered, so the proof that stands has ended: neither answer waits for it to age out. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordTheNextAnswerAtOnceAfterAListingThatStopped(boolean refused) throws InterruptedException {
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        collaboratorSyncService = collaborators;
        Repository project = prepareProject();
        project.setVisibility(Repository.Visibility.PRIVATE);
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        var stopped = new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE);
        ReaderListing answer = refused ? new ReaderListing.NotListable() : new ReaderListing.Listed(Set.of(22L));
        when(collaborators.listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID))
                .thenReturn(stopped, answer);
        when(syncTargetProvider.readersListingDue(eq(WORKSPACE_ID), eq(77L), any(), any()))
                .thenReturn(false);
        var scope = scopeSync();

        scope.syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);
        verify(syncTargetProvider, never()).recordRepositoryReaders(any(), any());
        scope.syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, times(1)).recordRepositoryReaders(any(), any());
        verify(syncTargetProvider).recordRepositoryReaders(any(), eq(answer));
    }

    @Test
    void shouldFinishTheProjectWhenTheListingOfReadersFails() throws InterruptedException {
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        collaboratorSyncService = collaborators;
        Repository project = prepareProject();
        project.setVisibility(Repository.Visibility.PRIVATE);
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));
        when(collaborators.listReaders(WORKSPACE_ID, "course/project", PROJECT_NATIVE_ID))
                .thenThrow(new IllegalStateException("synthetic listing failure"));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider, never()).recordRepositoryReaders(any(), any());
        verify(repositoryRepository).updateLastSyncAt(eq(99L), any());
    }

    @ParameterizedTest
    @EnumSource(value = Repository.Visibility.class, names = "PRIVATE", mode = EnumSource.Mode.EXCLUDE)
    void shouldListNoReadersOfAProjectThatMorePeopleReadThanAListingNames(Repository.Visibility visibility)
            throws InterruptedException {
        var collaborators = mock(GitLabCollaboratorSyncService.class);
        collaboratorSyncService = collaborators;
        Repository project = prepareProject();
        project.setVisibility(visibility);
        when(collaborators.syncCollaboratorsForRepository(eq(WORKSPACE_ID), eq(project), any()))
                .thenReturn(SyncResult.completed(1));

        scopeSync().syncWorkspaceNow(WORKSPACE_ID, syncJobHandle, SyncJobType.INITIAL);

        verify(syncTargetProvider).recordRepositoryReaders(any(), eq(new ReaderListing.NotListable()));
        verify(collaborators, never()).listReaders(anyLong(), any(), anyLong());
    }

    private Repository prepareProject() {
        Repository project = new Repository();
        project.setId(99L);
        project.setNativeId(PROJECT_NATIVE_ID);
        project.setNameWithOwner("course/project");
        GitLabAdmissionTestFixtures.permit(projectAdmission, WORKSPACE_ID, project, 77L);
        when(repositoryRepository.findAllByWorkspaceMonitors(WORKSPACE_ID)).thenReturn(List.of(project));
        var target = SyncTargetTestBuilder.syncTarget()
                .id(77L)
                .nativeId(PROJECT_NATIVE_ID)
                .scopeId(WORKSPACE_ID)
                .repositoryNameWithOwner("course/project")
                .build();
        session = new SyncSession(
                WORKSPACE_ID,
                "my-workspace",
                "My Workspace",
                "my-group",
                null,
                "https://gitlab.com",
                List.of(target),
                session.syncContext());
        when(syncTargetProvider.getSyncSession(WORKSPACE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(session));
        when(syncTargetProvider.getSyncTargetsForScope(WORKSPACE_ID)).thenReturn(List.of(target));
        project.setProviderId(1L);
        var metadata = mock(GitLabProjectResponse.class);
        lenient()
                .when(projectSyncService.fetchProjectById(WORKSPACE_ID, PROJECT_NATIVE_ID))
                .thenReturn(Optional.of(metadata));
        lenient()
                .when(projectSyncService.persistProject(eq(metadata), eq(1L), any()))
                .thenReturn(Optional.of(project));
        return project;
    }

    /** A scope sync over the sync services this test set. No limit holds it, unless the test says so. */
    private GitLabScopeSync scopeSync() {
        var repositorySync = new GitLabRepositorySync(
                syncTargetProvider,
                repositoryRepository,
                graphQlClientProvider,
                mock(WorkspaceActorSelector.class),
                projectSyncService,
                activityLedgerRepair,
                projectAdmission,
                labelSyncService,
                milestoneSyncService,
                issueSyncService,
                mergeRequestSyncService,
                collaboratorSyncService,
                null,
                commitBackfillService,
                mergeRequestLinker,
                subIssueSyncService,
                null);
        return new GitLabScopeSync(
                syncTargetProvider,
                syncContextProvider,
                deletionSweepService,
                organizationLinkService,
                repositoryMonitors,
                workspaceLookup,
                repositorySync,
                groupSyncService,
                groupMemberSyncService,
                issueTypeSyncService,
                teamSyncService,
                membershipProjection);
    }

    private SyncJob existingActiveJob() {
        SyncJob job = new SyncJob(
                WORKSPACE_ID,
                CONNECTION_ID,
                IntegrationKind.GITLAB,
                SyncJobType.RECONCILIATION,
                SyncJobTrigger.SCHEDULED,
                null);
        ReflectionTestUtils.setField(job, "id", 500L);
        return job;
    }

    /** The job's warning names the phase and what did not complete, so its detail says where the run fell short. */
    private void verifyWarning(SyncPhase phase, String step) {
        verify(syncJobHandle)
                .reportWarnings(argThat((SyncProgress detail) ->
                        detail.phase() == phase && detail.currentStep().equals(step)));
        verify(syncJobHandle, never()).reportWarnings();
    }
}
