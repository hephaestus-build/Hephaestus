package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.Project;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.work.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;

/**
 * The cooldown contract behind {@code GitLabIntegrationSyncRunner}'s single-pass backfill: a
 * repository that did work is parked for {@code COOLDOWN_NORMAL} (5 minutes), so a second pass
 * launched back-to-back can only skip exactly what the first one advanced. That is why the runner
 * does one pass per job instead of looping.
 */
@Tag("unit")
class GitLabHistoricalBackfillServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final Long SCOPE_ID = 100L;
    private static final Long SYNC_TARGET_ID = 7L;
    private static final String REPO = "acme/widgets";

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private ProjectRepository repositoryRepository;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private GitLabIssueSyncService issueSyncService;

    @Mock
    private SyncExecutionHandle handle;

    @Mock
    private ActivityLedgerRepair ledger;

    @Mock
    private MergeRequestRepository pullRequests;

    @Mock
    private GitLabIssueRepository issues;

    @Mock
    private GitLabMergeRequestSyncService mergeRequests;

    private GitLabHistoricalBackfillService service;
    private GitLabProjectAdmission.ProjectRead originalPermit;

    @BeforeEach
    void setUp() {
        // Merge-request backfill is out of scope here; issues alone exercise the cooldown.
        service = service(null);

        Project repository = new Project();
        repository.setId(42L);
        repository.setNativeId(1L);
        repository.setProviderId(20L);
        repository.setPathWithNamespace(REPO);
        originalPermit = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, SYNC_TARGET_ID);
        lenient()
                .when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(20L));
        lenient()
                .when(repositoryRepository.findByProviderIdAndNativeId(20L, 1L))
                .thenReturn(Optional.of(repository));

        lenient()
                .when(syncTargetProvider.getSyncSessions(IntegrationKind.GITLAB))
                .thenReturn(List.of(session()));
        lenient()
                .when(syncTargetProvider.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(session()));
    }

    private GitLabHistoricalBackfillService service(@Nullable GitLabMergeRequestSyncService mrSync) {
        return new GitLabHistoricalBackfillService(
                syncTargetProvider,
                repositoryRepository,
                repositorySources,
                issueSyncService,
                mrSync,
                new SyncSchedulerProperties(
                        7,
                        "0 0 3 * * *",
                        15,
                        new BackfillProperties(true, 50, 100, 60),
                        new FilterProperties(Set.of(), Set.of())),
                ledger,
                pullRequests,
                issues,
                projectAdmission);
    }

    @Test
    void shouldWarnInsteadOfReadingAnotherInstanceWhenThereIsNoConnectedProvider() {
        when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.empty());
        service.repairCompletedRepositories(SCOPE_ID, handle);
        verify(handle).reportWarnings();
        verify(ledger, never()).reconcileRepository(anyLong(), anyLong());
    }

    @ParameterizedTest
    @CsvSource({"79,100,true", "80,100,false", "99,100,false", "0,19,false"})
    void shouldRestartCompletedHistoryForAMaterialGapWhenDiscussionsAreWhole(long stored, int total, boolean restart) {
        var target = completedTarget(7L);
        prepareAdminRepair(List.of(target));
        when(pullRequests.countByProject_Id(42L)).thenReturn(stored);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenReturn(total);
        service.repairCompletedRepositories(SCOPE_ID, handle);
        verify(ledger).reconcileRepository(SCOPE_ID, 42L);
        if (restart) verify(syncTargetProvider).restartCompletedBackfill(SCOPE_ID, 7L, total, stored, false);
        else
            verify(syncTargetProvider, never())
                    .restartCompletedBackfill(eq(SCOPE_ID), eq(7L), eq(total), eq(stored), anyBoolean());
    }

    @Test
    void shouldReopenGitLabHistoryForUnknownIssueCountsWithoutAMergeRequestGap() {
        prepareAdminRepair(List.of(completedTarget(7L)));
        when(pullRequests.countByProject_Id(42L)).thenReturn(100L);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenReturn(100);
        when(issues.existsByProject_IdAndDeletedAtIsNullAndUserNotesCountIsNull(42L))
                .thenReturn(true);

        service.repairCompletedRepositories(SCOPE_ID, handle);

        verify(syncTargetProvider).restartCompletedBackfill(SCOPE_ID, 7L, 100, 100L, true);
    }

    @Test
    void shouldWarnWhenTheUnknownIssueCountRepairRestartIsRefused() {
        prepareAdminRepair(List.of(completedTarget(7L)));
        when(pullRequests.countByProject_Id(42L)).thenReturn(100L);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenReturn(100);
        when(issues.existsByProject_IdAndDeletedAtIsNullAndUserNotesCountIsNull(42L))
                .thenReturn(true);
        when(syncTargetProvider.restartCompletedBackfill(SCOPE_ID, 7L, 100, 100L, true))
                .thenReturn(Optional.empty());

        service.repairCompletedRepositories(SCOPE_ID, handle);

        verify(handle).reportWarnings();
    }

    @Test
    void shouldWarnWhenTheTokenIsRenewedBeforeTheRepairReopensTheHistory() {
        prepareAdminRepair(List.of(completedTarget(7L)));
        when(pullRequests.countByProject_Id(42L)).thenReturn(10L);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenAnswer(call -> {
            GitLabAdmissionTestFixtures.renew(projectAdmission, originalPermit);
            return 100;
        });

        service.repairCompletedRepositories(SCOPE_ID, handle);

        verify(handle).reportWarnings();
        verify(syncTargetProvider, never())
                .restartCompletedBackfill(anyLong(), anyLong(), anyInt(), anyLong(), anyBoolean());
    }

    @Test
    void shouldRestartCompletedHistoryForAnUnreadDiscussionWithoutARowGap() {
        prepareAdminRepair(List.of(completedTarget(7L)));
        when(pullRequests.countByProject_Id(42L)).thenReturn(100L);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenReturn(100);
        when(pullRequests.existsUnfinishedDiscussions(42L)).thenReturn(true);

        service.repairCompletedRepositories(SCOPE_ID, handle);

        verify(syncTargetProvider).restartCompletedBackfill(SCOPE_ID, 7L, 100, 100L, true);
    }

    @Test
    void shouldWarnWhenAnUnreadDiscussionRepairRestartIsRefused() {
        prepareAdminRepair(List.of(completedTarget(7L)));
        when(pullRequests.countByProject_Id(42L)).thenReturn(100L);
        when(mergeRequests.countMergeRequests(SCOPE_ID, REPO)).thenReturn(100);
        when(pullRequests.existsUnfinishedDiscussions(42L)).thenReturn(true);
        when(syncTargetProvider.restartCompletedBackfill(SCOPE_ID, 7L, 100, 100L, true))
                .thenReturn(Optional.empty());

        service.repairCompletedRepositories(SCOPE_ID, handle);

        verify(handle).reportWarnings();
    }

    @Test
    void shouldWarnAndContinueGitLabAdminRepairAfterOneRepositoryFails() {
        var good = SyncTargetTestBuilder.syncTarget()
                .id(8L)
                .scopeId(SCOPE_ID)
                .nativeId(2L)
                .repositoryPathWithNamespace("acme/other")
                .pullRequestBackfillHighWaterMark(1000)
                .pullRequestBackfillCheckpoint(0)
                .build();
        prepareAdminRepair(List.of(completedTarget(7L), good));
        var other = new Project();
        other.setId(43L);
        other.setNativeId(2L);
        other.setProviderId(20L);
        other.setPathWithNamespace("acme/other");
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, other, 8L);
        when(repositoryRepository.findByProviderIdAndNativeId(20L, 2L)).thenReturn(Optional.of(other));
        when(ledger.reconcileRepository(SCOPE_ID, 42L)).thenThrow(new IllegalStateException("Database unavailable"));
        when(mergeRequests.countMergeRequests(SCOPE_ID, "acme/other")).thenReturn(100);
        when(pullRequests.countByProject_Id(43L)).thenReturn(100L);
        service.repairCompletedRepositories(SCOPE_ID, handle);
        verify(handle).reportWarnings();
        verify(ledger).reconcileRepository(SCOPE_ID, 42L);
        verify(ledger).reconcileRepository(SCOPE_ID, 43L);
        verify(mergeRequests).countMergeRequests(SCOPE_ID, "acme/other");
    }

    private void prepareAdminRepair(List<SyncTarget> targets) {
        var repository = new Project();
        repository.setId(42L);
        repository.setNativeId(1L);
        repository.setProviderId(20L);
        repository.setPathWithNamespace(REPO);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, SYNC_TARGET_ID);
        when(repositoryRepository.findByProviderIdAndNativeId(20L, 1L)).thenReturn(Optional.of(repository));
        when(syncTargetProvider.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new SyncSession(
                        SCOPE_ID,
                        "acme",
                        "Acme",
                        "acme",
                        null,
                        null,
                        targets,
                        new SyncContext(SCOPE_ID, "acme", "Acme", null),
                        1L)));
        service = service(mergeRequests);
    }

    private static SyncTarget completedTarget(long id) {
        return SyncTargetTestBuilder.syncTarget()
                .id(id)
                .scopeId(SCOPE_ID)
                .repositoryPathWithNamespace(REPO)
                .pullRequestBackfillHighWaterMark(1000)
                .pullRequestBackfillCheckpoint(0)
                .build();
    }

    @Test
    void shouldPropagateUnreadableCredentialWhenScopedPassReadsItsSession() {
        CredentialUnreadableException unreadable =
                new CredentialUnreadableException(50, IntegrationKind.GITLAB, new IllegalStateException());
        when(syncTargetProvider.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                .thenThrow(unreadable);

        assertThatThrownBy(() -> service.runBackfillPass(SCOPE_ID, handle)).isSameAs(unreadable);
        verify(issueSyncService, never()).backfillIssues(any(), any(), any(), anyInt(), any());
    }

    @Test
    void shouldSkipHistoricalFetchWhenRepositoryIsUnavailable() {
        when(syncTargetProvider.isRepositoryUnavailable(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(true);
        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();
        verify(issueSyncService, never()).backfillIssues(any(), any(), any(), anyInt(), any());
    }

    @Test
    void scheduledPassAfterAProductiveOneIsGatedByTheSuccessCooldown() {
        // One page of issues with more to come: the repository is nowhere near backfilled.
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(25, 100, 124, "cursor-2", false, false));

        // No handle: this is the 60s scheduler tick, which the success cooldown exists to space out.
        int firstPass = service.runBackfillPass(SCOPE_ID, null);
        int secondPass = service.runBackfillPass(SCOPE_ID, null);

        assertThat(firstPass).isEqualTo(1);
        assertThat(secondPass).isZero();
        verify(issueSyncService, times(1)).backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any());
        verify(syncTargetProvider).updateSyncError(SYNC_TARGET_ID, SyncPass.HISTORICAL_BACKFILL, null);
    }

    @Test
    void jobDrivenPassIgnoresTheSuccessCooldownSoAManualBackfillDrains() {
        // Same repository, same "more history remains" answer — but an administrator is driving.
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(25, 100, 124, "cursor-2", false, false));

        int firstPass = service.runBackfillPass(SCOPE_ID, handle);
        int secondPass = service.runBackfillPass(SCOPE_ID, handle);

        // The success cooldown is tick-spacing for the scheduler, not a limit on a job the admin
        // asked for; otherwise "Run backfill" would stop after one page on GitLab and drain on GitHub.
        assertThat(firstPass).isEqualTo(1);
        assertThat(secondPass).isEqualTo(1);
        verify(issueSyncService, times(2)).backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any());
    }

    @Test
    void errorBackoffGatesTheJobDrivenPassToo() {
        // A vendor that just failed is backed off for everybody — an admin click cannot hammer it.
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(0, 0, 0, null, false, true));

        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();
        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();

        verify(issueSyncService, times(1)).backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any());
        verify(syncTargetProvider)
                .updateSyncError(SYNC_TARGET_ID, SyncPass.HISTORICAL_BACKFILL, "Historical issue backfill aborted");
    }

    @Test
    void shouldLeaveTheRepositoryEligibleWhenTheBatchReportsNoProgress() {
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(0, -1, -1, null, false, false));

        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();
        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();

        // Not cooled down — the gate is on work performed, not on having been visited.
        verify(issueSyncService, times(2)).backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any());
    }

    @Test
    void cancellationBetweenRepositoriesStopsThePass() {
        when(handle.isCancellationRequested()).thenReturn(true);

        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isZero();

        verify(issueSyncService, times(0)).backfillIssues(any(), any(), any(), anyInt(), any());
    }

    @Test
    void shouldNotTreatAReplacementMonitorAsTheOriginalPendingTarget() {
        var replacement = SyncTargetTestBuilder.syncTarget()
                .id(8L)
                .scopeId(SCOPE_ID)
                .repositoryPathWithNamespace(REPO)
                .build();
        var replacementSession = new SyncSession(
                SCOPE_ID,
                "acme",
                "Acme",
                "acme",
                null,
                null,
                List.of(replacement),
                session().syncContext(),
                1L);
        when(syncTargetProvider.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(replacementSession));

        assertThat(service.hasPendingTargets(SCOPE_ID, Set.of(SYNC_TARGET_ID))).isFalse();
        assertThat(service.hasPendingTargets(SCOPE_ID, Set.of(8L))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDiscardALostPermitWithoutStateOrCooldownAndContinueOtherTargets(boolean throwsAfterRemoval) {
        var otherPermit = addAnotherProject();
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), eq(originalPermit)))
                .thenAnswer(invocation -> {
                    when(projectAdmission.hold(originalPermit)).thenReturn(false);
                    if (throwsAfterRemoval) throw new IllegalStateException("Monitor removed during read");
                    return new BackfillBatchResult(0, 0, 0, null, false, true);
                });
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), eq(otherPermit)))
                .thenReturn(new BackfillBatchResult(25, 100, 124, "other-next", false, false));

        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isEqualTo(1);

        verify(syncTargetProvider, never())
                .updateBackfillState(eq(SYNC_TARGET_ID), eq(SyncCursorKind.ISSUE), any(), any(), any());
        verify(syncTargetProvider, never()).updateSyncCursor(eq(SYNC_TARGET_ID), any(), any());
        verify(syncTargetProvider, never()).updateSyncError(eq(SYNC_TARGET_ID), any(), any());
        verify(syncTargetProvider).updateBackfillState(8L, SyncCursorKind.ISSUE, null, 100, null);
        verify(handle, never()).progress(any(), any(), argThat(progress -> REPO.equals(progress.currentRepository())));
        verify(handle).progress(any(), any(), argThat(progress -> "acme/other".equals(progress.currentRepository())));

        // Restoring the same permit lets a scheduled pass retry immediately: no error cooldown was stored.
        when(projectAdmission.hold(originalPermit)).thenReturn(true);
        doReturn(new BackfillBatchResult(25, 100, 124, "retry-next", false, false))
                .when(issueSyncService)
                .backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), eq(originalPermit));
        assertThat(service.runBackfillPass(SCOPE_ID, null)).isEqualTo(1);
        verify(issueSyncService, times(2)).backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), eq(originalPermit));
    }

    /**
     * The issue history is a listing during which the token was renewed, so its place is not recorded. An error of an
     * earlier batch stays too.
     */
    @Test
    void shouldRecordHowFarTheMergeRequestsCameWhenTheTokenIsRenewedDuringTheIssues() {
        renewTheTokenDuringTheIssues();
        when(mergeRequests.backfillMergeRequests(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(25, 200, 224, "merge-requests-2", false, false));

        assertThat(service(mergeRequests).runBackfillPass(SCOPE_ID, handle)).isEqualTo(1);

        verify(syncTargetProvider).updateSyncCursor(SYNC_TARGET_ID, SyncCursorKind.PULL_REQUEST, "merge-requests-2");
        verify(syncTargetProvider, never()).updateSyncCursor(eq(SYNC_TARGET_ID), eq(SyncCursorKind.ISSUE), any());
        verify(syncTargetProvider)
                .updateBackfillState(eq(SYNC_TARGET_ID), eq(SyncCursorKind.ISSUE), isNull(), isNull(), notNull());
        verify(syncTargetProvider, never()).updateSyncError(eq(SYNC_TARGET_ID), any(), any());
    }

    @Test
    void shouldRepairTheActivityWhenTheTokenIsRenewedDuringTheIssues() {
        renewTheTokenDuringTheIssues();
        firstRepositoryCompleted();

        service.runBackfillPass(SCOPE_ID, handle);

        verify(ledger).reconcileRepository(SCOPE_ID, 42L);
    }

    /** The issue history came through before, and the next batch reads this page of merge requests again. */
    @Test
    void shouldNotRecordTheMergeRequestsWhenTheTokenIsRenewedDuringThem() {
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(25, 100, 124, "cursor-2", false, false));
        when(mergeRequests.backfillMergeRequests(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenAnswer(call -> {
                    GitLabAdmissionTestFixtures.renew(projectAdmission, originalPermit);
                    return new BackfillBatchResult(25, 200, 224, "merge-requests-2", false, false);
                });

        service(mergeRequests).runBackfillPass(SCOPE_ID, handle);

        verify(syncTargetProvider).updateSyncCursor(SYNC_TARGET_ID, SyncCursorKind.ISSUE, "cursor-2");
        verify(syncTargetProvider, never())
                .updateSyncCursor(eq(SYNC_TARGET_ID), eq(SyncCursorKind.PULL_REQUEST), any());
        verify(syncTargetProvider, never()).updateSyncError(eq(SYNC_TARGET_ID), any(), any());
    }

    /** An item of the first batch is owed, so the history goes on from a place that only this process knows. */
    @Test
    void shouldReadTheSamePageAgainWhenTheTokenIsRenewedWhileAnItemIsOwed() {
        var cursors = new ArrayList<String>();
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenAnswer(call -> {
                    cursors.add(call.getArgument(2));
                    if (cursors.size() == 1)
                        return new BackfillBatchResult(24, 100, 124, "cursor-2", false, false, 1, "cursor-1");
                    GitLabAdmissionTestFixtures.renew(projectAdmission, originalPermit);
                    return new BackfillBatchResult(25, 75, 99, "cursor-3", false, false);
                });

        for (int pass = 0; pass < 3; pass++) service.runBackfillPass(SCOPE_ID, handle);

        assertThat(cursors).containsExactly("cursor-1", "cursor-2", "cursor-2");
    }

    @Test
    void shouldGoOnWithTheNextProjectWhenTheConnectionOfOneEnds() {
        addAnotherProject();
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenReturn(new BackfillBatchResult(25, 100, 124, "cursor-2", false, false));
        when(projectAdmission.renewed(originalPermit)).thenThrow(new ConnectionEndedException(SCOPE_ID));

        assertThat(service.runBackfillPass(SCOPE_ID, handle)).isEqualTo(1);

        verify(syncTargetProvider).updateSyncCursor(8L, SyncCursorKind.ISSUE, "cursor-2");
    }

    @Test
    void shouldStopBeforeTheNextRepositoryWhenTheRunIsLostDuringLedgerRepair() {
        useTwoTargets();
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), eq(originalPermit)))
                .thenReturn(new BackfillBatchResult(25, 1, 25, null, true, false));
        firstRepositoryCompleted();
        when(ledger.reconcileRepository(SCOPE_ID, 42L)).thenThrow(SyncRunLostException.class);

        assertThatThrownBy(() -> service.runBackfillPass(SCOPE_ID, handle)).isInstanceOf(SyncRunLostException.class);

        verify(ledger).reconcileRepository(SCOPE_ID, 42L);
        verify(syncTargetProvider, never()).isRepositoryUnavailable(SCOPE_ID, 8L);
        verify(repositoryRepository, never()).findByProviderIdAndNativeId(20L, 2L);
    }

    private void firstRepositoryCompleted() {
        when(syncTargetProvider.findSyncTargetById(SYNC_TARGET_ID))
                .thenReturn(Optional.of(SyncTargetTestBuilder.syncTarget()
                        .id(SYNC_TARGET_ID)
                        .issueBackfillHighWaterMark(500)
                        .issueBackfillCheckpoint(0)
                        .pullRequestBackfillHighWaterMark(1000)
                        .pullRequestBackfillCheckpoint(0)
                        .build()));
    }

    private void useTwoTargets() {
        var otherTarget = SyncTargetTestBuilder.syncTarget()
                .id(8L)
                .scopeId(SCOPE_ID)
                .nativeId(2L)
                .repositoryPathWithNamespace("acme/other")
                .lastIssuesSyncedAt(Instant.now())
                .issueBackfillHighWaterMark(500)
                .issueBackfillCheckpoint(125)
                .issueSyncCursor("other-cursor")
                .build();
        var twoTargets = new SyncSession(
                SCOPE_ID,
                "acme",
                "Acme",
                "acme",
                null,
                null,
                List.of(target(), otherTarget),
                session().syncContext(),
                1L);
        when(syncTargetProvider.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(twoTargets));
    }

    private GitLabProjectAdmission.ProjectRead addAnotherProject() {
        useTwoTargets();
        var other = new Project();
        other.setId(43L);
        other.setNativeId(2L);
        other.setProviderId(20L);
        other.setPathWithNamespace("acme/other");
        var permit = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, other, 8L);
        when(repositoryRepository.findByProviderIdAndNativeId(20L, 2L)).thenReturn(Optional.of(other));
        return permit;
    }

    private void renewTheTokenDuringTheIssues() {
        when(issueSyncService.backfillIssues(eq(SCOPE_ID), any(), any(), anyInt(), any()))
                .thenAnswer(call -> {
                    GitLabAdmissionTestFixtures.renew(projectAdmission, originalPermit);
                    return new BackfillBatchResult(25, 100, 124, "cursor-2", false, false);
                });
    }

    private static SyncSession session() {
        return new SyncSession(
                SCOPE_ID,
                "acme",
                "Acme",
                "acme",
                null,
                null,
                List.of(target()),
                new SyncContext(SCOPE_ID, "acme", "Acme", null),
                1L);
    }

    /** A target past initial sync with issue backfill still pending — the only shape that backfills. */
    private static SyncTarget target() {
        return SyncTargetTestBuilder.syncTarget()
                .id(SYNC_TARGET_ID)
                .scopeId(SCOPE_ID)
                .authMode(AuthMode.ACCESS_TOKEN)
                .repositoryPathWithNamespace(REPO)
                .lastIssuesSyncedAt(Instant.now()) // initial sync done, so backfill is allowed
                .issueBackfillHighWaterMark(500) // initialized
                .issueBackfillCheckpoint(125) // still counting down, so not complete
                .issueSyncCursor("cursor-1")
                .build();
    }
}
