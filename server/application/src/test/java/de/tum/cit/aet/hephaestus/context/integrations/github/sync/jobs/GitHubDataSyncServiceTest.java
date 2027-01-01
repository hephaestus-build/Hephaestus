package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.GitRefusal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncProgress;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReadersRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitFetchFailures;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubTokenAccounts;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.CommitMetadataEnrichmentService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService.SyncedOrganization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter.OrganizationSyncedEvent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestCommitSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryIdentityMismatchException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService.ListedCollaborator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.stubbing.Answer;
import org.springframework.dao.TransientDataAccessResourceException;

/**
 * Unit tests for {@link GitHubDataSyncService#syncSyncTarget}, guarding two data-loss hazards in the
 * incremental path:
 *
 * <ol>
 *   <li>Sub-syncs must not be short-circuited when {@code repository.updatedAt} has not advanced.
 *       GitHub does not bump that field when an issue/PR is opened or commented on, so keying off it
 *       silently never ingests new PRs.</li>
 *   <li>The incremental path must not read or write {@code issueSyncCursor} /
 *       {@code pullRequestSyncCursor}, which are owned by the CREATED_AT-ordered historical backfill.
 *       Resuming an UPDATED_AT-ordered query from a CREATED_AT cursor skips the newest items and
 *       clobbers backfill's checkpoint.</li>
 * </ol>
 */
class GitHubDataSyncServiceTest extends BaseUnitTest {

    private static final long SCOPE_ID = 1L;
    private static final SourceGrant GRANT =
            new SourceGrant(SCOPE_ID, new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, 0L));
    private static final long SYNC_TARGET_ID = 42L;
    private static final long REPOSITORY_ID = 100L;
    private static final long PROVIDER_ID = 7L;
    private static final String REPO_NAME = "acme/widgets";

    /** Frozen so a re-synced repo reports a bit-identical "unchanged" updatedAt. */
    private static final Instant REPO_UPDATED_AT = Instant.parse("2026-07-01T00:00:00Z");

    private static final Instant REPOSITORY_READ_AT = Instant.parse("2026-11-21T02:00:00Z");

    @Mock
    private IdentityProviderLookup identityProviders;

    @Mock
    private SyncTargetProvider syncTargetProvider;

    @Mock
    private RecentRepositoryReads recentReads;

    @Mock
    private WorkspaceOrganizationMembershipAdapter organizationMembershipListener;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private GitHubLabelSyncService labelSyncService;

    @Mock
    private GitHubMilestoneSyncService milestoneSyncService;

    @Mock
    private GitHubIssueSyncService issueSyncService;

    @Mock
    private GitHubIssueDependencySyncService issueDependencySyncService;

    @Mock
    private GitHubIssueTypeSyncService issueTypeSyncService;

    @Mock
    private GitHubSubIssueSyncService subIssueSyncService;

    @Mock
    private GitHubPullRequestSyncService pullRequestSyncService;

    @Mock
    private GitHubPullRequestCommitSyncService pullRequestCommitSyncService;

    @Mock
    private GitHubTeamSyncService teamSyncService;

    @Mock
    private GitHubOrganizationSyncService organizationSyncService;

    @Mock
    private GitHubRepositorySyncService repositorySyncService;

    @Mock
    private GitHubCollaboratorSyncService collaboratorSyncService;

    @Mock
    private GitHubCommitBackfillService commitBackfillService;

    @Mock
    private CommitMetadataEnrichmentService commitMetadataEnrichmentService;

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @Mock
    private GitHubTokenAccounts tokenAccounts;

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    private ConnectionFencingToken connection = GRANT.connection();

    private GitHubDataSyncService service;

    @BeforeEach
    void setUp() {
        SyncSchedulerProperties properties = new SyncSchedulerProperties(
                7,
                "0 0 3 * * *",
                15, // cooldownMinutes
                new BackfillProperties(false, 50, 100, 60),
                new FilterProperties(Set.of()));

        service = new GitHubDataSyncService(
                properties,
                identityProviders,
                syncTargetProvider,
                recentReads,
                organizationMembershipListener,
                repositoryRepository,
                labelSyncService,
                milestoneSyncService,
                issueSyncService,
                issueDependencySyncService,
                issueTypeSyncService,
                subIssueSyncService,
                pullRequestSyncService,
                pullRequestCommitSyncService,
                teamSyncService,
                organizationSyncService,
                repositorySyncService,
                collaboratorSyncService,
                commitBackfillService,
                commitMetadataEnrichmentService,
                new GitHubExceptionClassifier(metrics),
                tokenAccounts,
                graphQlClientProvider,
                SourceWritesFixture.over(new PassThroughTransactionTemplate(), () -> connection));

        Repository repository = new Repository();
        repository.setId(REPOSITORY_ID);
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner(REPO_NAME);
        // GitHub leaves updatedAt untouched when a PR is opened, so a re-synced repository reports the
        // very same timestamp already stored.
        repository.setUpdatedAt(REPO_UPDATED_AT);

        when(syncTargetProvider.isScopeActiveForSync(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(true);
        lenient()
                .when(identityProviders.findId(IdentityProviderType.GITHUB, "https://github.com"))
                .thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(syncTargetProvider.beginReadersProof(
                        eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID)))
                .thenReturn(new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 0, REPOSITORY_READ_AT));
        lenient()
                .when(repositoryRepository.findByNativeIdAndServerId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(repository));
        // Re-sync returns the same entity with an unchanged updatedAt. Lenient: the NOT_FOUND
        // rename/delete tests re-stub this to throw, which would otherwise flag this as unused.
        lenient()
                .when(repositorySyncService.syncRepository(
                        eq(SCOPE_ID), eq(REPO_NAME), eq(PROVIDER_ID), eq(NATIVE_ID), any()))
                .thenReturn(Optional.of(repository));

        lenient().when(labelSyncService.syncLabelsForRepository(any(), any())).thenReturn(SyncResult.completed(0));
        lenient()
                .when(milestoneSyncService.syncMilestonesForRepository(any(), any()))
                .thenReturn(SyncResult.completed(0));
        lenient()
                .when(commitBackfillService.backfillCommits(any(), any(), any()))
                .thenReturn(0);
        lenient()
                .when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(3), null));
        lenient()
                .when(pullRequestSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(2), null));
    }

    /**
     * Builds a sync target that has already completed an initial issue/PR sync and whose
     * collaborator/label/milestone cooldowns are still warm, so the only remaining work is
     * issues and PRs.
     *
     * @param issueCursor       value for the backfill-owned issue cursor column
     * @param pullRequestCursor value for the backfill-owned PR cursor column
     */
    private static SyncTarget syncTarget(@Nullable String issueCursor, @Nullable String pullRequestCursor) {
        var builder = recentlySynced();
        if (issueCursor != null) builder.issueSyncCursor(issueCursor);
        if (pullRequestCursor != null) builder.pullRequestSyncCursor(pullRequestCursor);
        return builder.build();
    }

    private static SyncTargetTestBuilder recentlySynced() {
        // All timestamps recent => within cooldown and initial sync "completed".
        Instant recent = Instant.now();
        return SyncTargetTestBuilder.syncTarget()
                .id(SYNC_TARGET_ID)
                .scopeId(SCOPE_ID)
                .nativeId(NATIVE_ID)
                .repositoryNameWithOwner(REPO_NAME)
                .lastLabelsSyncedAt(recent)
                .lastMilestonesSyncedAt(recent)
                .lastIssuesSyncedAt(recent)
                .lastPullRequestsSyncedAt(recent)
                .lastCollaboratorsSyncedAt(recent)
                .lastFullSyncAt(recent);
    }

    private static final long NATIVE_ID = 555L;

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSetNoCooldownForTheListThatLostTheInstallation(boolean labels) {
        var target = recentlySynced()
                .lastLabelsSyncedAt(Instant.EPOCH)
                .lastMilestonesSyncedAt(Instant.EPOCH)
                .build();
        var gone = new InstallationNotFoundException(100L);
        if (labels)
            when(labelSyncService.syncLabelsForRepository(SCOPE_ID, REPOSITORY_ID))
                    .thenThrow(gone);
        else
            when(milestoneSyncService.syncMilestonesForRepository(SCOPE_ID, REPOSITORY_ID))
                    .thenThrow(gone);

        assertThatThrownBy(() -> service.syncSyncTarget(target)).isSameAs(gone);

        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.MILESTONES), any());
        verify(syncTargetProvider, times(labels ? 0 : 1))
                .updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.LABELS), any());
        verifyNoInteractions(issueSyncService, pullRequestSyncService);
    }

    @ParameterizedTest
    @EnumSource(SyncResult.Status.class)
    void shouldMoveTheTimeOfLabelsAndMilestonesOnlyAfterAWholeList(SyncResult.Status status) {
        var target = recentlySynced()
                .lastLabelsSyncedAt(Instant.EPOCH)
                .lastMilestonesSyncedAt(Instant.EPOCH)
                .build();
        var result = new SyncResult(status, 0);
        when(labelSyncService.syncLabelsForRepository(SCOPE_ID, REPOSITORY_ID)).thenReturn(result);
        when(milestoneSyncService.syncMilestonesForRepository(SCOPE_ID, REPOSITORY_ID))
                .thenReturn(result);

        service.syncSyncTarget(target);

        int moved = result.isAborted() ? 0 : 1;
        verify(syncTargetProvider, times(moved)).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.LABELS), any());
        verify(syncTargetProvider, times(moved))
                .updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.MILESTONES), any());
    }

    @Test
    void shouldRecordTheAccountThatTheOrganizationSyncRead() {
        organizationSyncReadsAccount(4242L);

        service.syncAllRepositories(SCOPE_ID, mock(SyncExecutionHandle.class));

        verify(tokenAccounts).recordAccount(SCOPE_ID, GRANT.connection().connectionId(), 4242L, "acme");
    }

    @Test
    void shouldKeepTheListedMembersWhenTheAccountCannotBeRecorded() {
        organizationSyncReadsAccount(4242L);
        var failure = new TransientDataAccessResourceException("The connection changed");
        doThrow(failure)
                .when(tokenAccounts)
                .recordAccount(SCOPE_ID, GRANT.connection().connectionId(), 4242L, "acme");

        service.syncAllRepositories(SCOPE_ID, mock(SyncExecutionHandle.class));

        verify(organizationMembershipListener)
                .onOrganizationMembershipsSynced(
                        new OrganizationSyncedEvent(GRANT.connection(), 3L, "acme", true, Set.of(9L)));
    }

    private void organizationSyncReadsAccount(long accountId) {
        when(syncTargetProvider.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(List.of(recentlySynced().build()));
        when(syncTargetProvider.getSyncMetadata(eq(SCOPE_ID), any()))
                .thenReturn(
                        Optional.of(new SyncTargetProvider.SyncMetadata(SCOPE_ID, "Acme", "acme", null, null, null)));
        var organization = new Organization();
        organization.setId(3L);
        organization.setNativeId(accountId);
        organization.setLogin("acme");
        when(organizationSyncService.syncOrganization(SCOPE_ID, "acme"))
                .thenReturn(new SyncedOrganization(organization, true, Set.of(9L), GRANT));
    }

    /** The first sync of a connection and the full sync at the start of the server run through here. */
    @Test
    void shouldGoOnWithEveryStepWhenTheTokenIsReplacedDuringIt() {
        var target = recentlySynced().lastIssuesSyncedAt(Instant.EPOCH).build();
        when(syncTargetProvider.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(List.of(target));
        when(syncTargetProvider.getSyncMetadata(eq(SCOPE_ID), any()))
                .thenReturn(
                        Optional.of(new SyncTargetProvider.SyncMetadata(SCOPE_ID, "Acme", "acme", null, null, null)));
        when(organizationSyncService.syncOrganization(SCOPE_ID, "acme")).thenAnswer(endedOnce(null));
        when(issueTypeSyncService.syncIssueTypesForScope(SCOPE_ID)).thenAnswer(endedOnce(0));
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenAnswer(endedOnce(new RecentSyncResult(SyncResult.completed(3), null)));
        when(teamSyncService.syncTeamsForOrganization(SCOPE_ID, "acme")).thenAnswer(endedOnce(OptionalInt.of(0)));
        when(issueDependencySyncService.syncDependenciesForScope(SCOPE_ID)).thenAnswer(endedOnce(0));
        when(subIssueSyncService.syncSubIssuesForScope(SCOPE_ID)).thenAnswer(endedOnce(0));
        var handle = mock(SyncExecutionHandle.class);

        service.syncAllRepositories(SCOPE_ID, handle);

        verify(organizationSyncService, times(2)).syncOrganization(SCOPE_ID, "acme");
        verify(issueTypeSyncService, times(2)).syncIssueTypesForScope(SCOPE_ID);
        verify(issueSyncService, times(2)).syncForRepository(any(), any(), any(), any());
        verify(teamSyncService, times(2)).syncTeamsForOrganization(SCOPE_ID, "acme");
        verify(issueDependencySyncService, times(2)).syncDependenciesForScope(SCOPE_ID);
        verify(subIssueSyncService, times(2)).syncSubIssuesForScope(SCOPE_ID);
        verify(handle, never()).reportCancelled();
        verify(handle, never()).reportWarnings(any());
    }

    @Test
    void shouldLeaveTheOtherRepositoriesWhenTheWorkspacePausesDuringTheSync() {
        when(syncTargetProvider.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(List.of(
                        recentlySynced().lastIssuesSyncedAt(Instant.EPOCH).build(),
                        recentlySynced()
                                .id(SYNC_TARGET_ID + 1)
                                .repositoryNameWithOwner("acme/second")
                                .lastIssuesSyncedAt(Instant.EPOCH)
                                .build()));
        when(syncTargetProvider.isScopeActiveForSync(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(true, true, true, false);
        var handle = mock(SyncExecutionHandle.class);

        service.syncAllRepositories(SCOPE_ID, handle);

        verify(issueSyncService).syncForRepository(any(), any(), any(), any());
        verify(handle).progress(eq(1), eq(2), any());
        verify(handle, never()).progress(eq(2), eq(2), any());
        verify(handle)
                .reportWarnings(SyncProgress.ofResource(
                        SyncPhase.REPOSITORIES, "Repository refresh did not complete.", "acme/second", null, null));
    }

    @Test
    void shouldReportNoWarningWhenThePauseLeavesOnlyRepositoriesThatAreNotDue() {
        when(syncTargetProvider.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(List.of(recentlySynced().build()));
        when(syncTargetProvider.isScopeActiveForSync(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(true, false);
        var handle = mock(SyncExecutionHandle.class);

        service.syncAllRepositories(SCOPE_ID, handle);

        verify(handle, never()).reportWarnings(any());
    }

    @Test
    void shouldSyncAnAddedRepositoryAgainWhenTheTokenIsReplacedDuringIt() {
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenAnswer(endedOnce(new RecentSyncResult(SyncResult.completed(3), null)));

        assertThat(service.syncAddedTarget(syncTarget(null, null))).isTrue();

        verify(issueSyncService, times(2)).syncForRepository(any(), any(), any(), any());
    }

    /** The first call ends because the token of the connection is replaced while it runs. */
    private <T extends @Nullable Object> Answer<T> endedOnce(T result) {
        var ended = new AtomicBoolean();
        return ignored -> {
            if (ended.getAndSet(true)) return result;
            connection = new ConnectionFencingToken(
                    connection.connectionId(), connection.kind(), 0L, connection.credentialGeneration() + 1);
            throw new ConnectionEndedException(SCOPE_ID);
        };
    }

    @Test
    void shouldPreserveSyncTargetWhenRenamedRepoHasStableIdOnNotFound() {
        // The repo was renamed upstream. Its local row (found by the old name) still exists, so metadata
        // re-sync answers 404 for both name and stable id. Access loss and deletion are indistinguishable,
        // so neither the monitor nor its retained work may be removed.
        SyncTarget target = syncTarget(null, null);
        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any()))
                .thenThrow(new RepositoryNotFoundOnGitProviderException(REPO_NAME));
        when(repositorySyncService.resolveRepositoryNameById(SCOPE_ID, NATIVE_ID))
                .thenThrow(new RepositoryNotFoundOnGitProviderException(REPO_NAME));

        lenient().when(repositoryRepository.findById(REPOSITORY_ID)).thenReturn(Optional.empty());

        boolean result = service.syncSyncTarget(target);

        // Neither the monitor nor the repository is deleted, and the cycle reports not-completed so it
        // retries.
        verify(syncTargetProvider, never()).removeSyncTarget(any());
        verify(repositoryRepository, never()).delete(any());
        verify(syncTargetProvider).recordRepositoryLoss(any());
        assertThat(result).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldTrackStableIdInsteadOfReusedNameWhenUnavailableOrHealthy(boolean unavailable) {
        var target = syncTarget(null, null);
        when(syncTargetProvider.isRepositoryUnavailable(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(unavailable);
        if (!unavailable) {
            when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any()))
                    .thenThrow(new RepositoryIdentityMismatchException(REPO_NAME, NATIVE_ID, NATIVE_ID + 1));
        }
        when(repositorySyncService.resolveRepositoryNameById(SCOPE_ID, NATIVE_ID))
                .thenReturn("owner/renamed");
        var repository = new Repository();
        repository.setId(REPOSITORY_ID + 1);
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner("owner/renamed");
        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq("owner/renamed"), anyLong(), eq(NATIVE_ID), any()))
                .thenReturn(Optional.of(repository));
        assertThat(service.syncSyncTarget(target)).isTrue();
        verify(issueSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID + 1), any(), any());
        verify(pullRequestSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID + 1), any(), any());
        verify(repositorySyncService, times(unavailable ? 0 : 1))
                .syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any());
        verify(syncTargetProvider).reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, "owner/renamed");
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, null);
    }

    @Test
    void shouldKeepUnavailableStateWhenResolvedNameReturnsAnotherRepository() {
        when(syncTargetProvider.isRepositoryUnavailable(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(true);
        when(repositorySyncService.resolveRepositoryNameById(SCOPE_ID, NATIVE_ID))
                .thenReturn(REPO_NAME);
        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any()))
                .thenThrow(new RepositoryIdentityMismatchException(REPO_NAME, NATIVE_ID, NATIVE_ID + 1));

        assertThat(service.syncSyncTarget(syncTarget(null, null))).isFalse();

        verify(syncTargetProvider, never()).recordRepositoryLoss(any());
        verify(syncTargetProvider).retryUnavailableRepository(SCOPE_ID, SYNC_TARGET_ID);
        verifyNoInteractions(
                issueSyncService, pullRequestSyncService, pullRequestCommitSyncService, commitBackfillService);
    }

    @Test
    void shouldSkipRepositoryAndCommitFetchWhenDailyRecheckIsNotDue() {
        when(syncTargetProvider.deferUnavailableRepository(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(true);
        service.syncSyncTarget(syncTarget(null, null));
        verify(repositorySyncService, never()).syncRepository(any(), any(), anyLong(), any(), any());
        verify(commitBackfillService, never()).backfillCommits(any(), any(), any());
        verify(pullRequestCommitSyncService, never()).readCommits(any(), any(), any());
    }

    @Test
    void shouldKeepRetainedWorkVisibleAfterAnotherWorkspaceResolvesARename() {
        var repository = new Repository();
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner("acme/renamed");
        when(repositoryRepository.findByNativeIdAndServerId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(repository));
        when(syncTargetProvider.deferUnavailableRepository(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(true);

        assertThat(service.syncSyncTarget(syncTarget(null, null))).isFalse();

        verify(syncTargetProvider).reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, "acme/renamed");
        verifyNoInteractions(
                repositorySyncService,
                issueSyncService,
                pullRequestSyncService,
                pullRequestCommitSyncService,
                commitBackfillService);
    }

    @ParameterizedTest
    @CsvSource({"true, true", "true, false", "false, true", "false, false"})
    void shouldRecordLossOnlyForTheOpenRepositoryOfAMissingInstallation(boolean hasLocalRepository, boolean missing) {
        if (!hasLocalRepository) {
            when(repositoryRepository.findByNativeIdAndServerId(NATIVE_ID, PROVIDER_ID))
                    .thenReturn(Optional.empty());
        }
        when(syncTargetProvider.isRepositoryUnavailable(SCOPE_ID, SYNC_TARGET_ID))
                .thenReturn(true);
        var failure = missing
                ? new InstallationNotFoundException(99L)
                : new InstallationRefusedException(99L, new IllegalStateException("fixture"));
        when(repositorySyncService.resolveRepositoryNameById(SCOPE_ID, NATIVE_ID))
                .thenThrow(failure);

        assertThatThrownBy(() -> service.syncSyncTarget(syncTarget(null, null))).isSameAs(failure);

        verify(syncTargetProvider, times(missing ? 0 : 1)).retryUnavailableRepository(SCOPE_ID, SYNC_TARGET_ID);
        verify(syncTargetProvider, times(missing ? 1 : 0))
                .recordRepositoryLoss(
                        new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 0, REPOSITORY_READ_AT));
        verifyNoInteractions(
                issueSyncService, pullRequestSyncService, pullRequestCommitSyncService, commitBackfillService);
    }

    @Test
    void shouldKeepNormalRetryWhenMetadataFetchIsRateLimited() {
        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any()))
                .thenReturn(Optional.empty());
        service.syncSyncTarget(syncTarget(null, null));
        verify(syncTargetProvider, never()).recordRepositoryLoss(any());
        verify(syncTargetProvider).retryUnavailableRepository(SCOPE_ID, SYNC_TARGET_ID);
        verify(commitBackfillService, never()).backfillCommits(any(), any(), any());
        verify(pullRequestCommitSyncService, never()).readCommits(any(), any(), any());
    }

    @Test
    void shouldReconcileMonitorIdentityOnEverySync() {
        // Successful metadata captures the stable id and current name for later rechecks.
        Repository resolved = new Repository();
        resolved.setId(REPOSITORY_ID);
        resolved.setNativeId(NATIVE_ID);
        resolved.setNameWithOwner(REPO_NAME);
        lenient()
                .when(repositoryRepository.findByNativeIdAndServerId(NATIVE_ID, PROVIDER_ID))
                .thenReturn(Optional.of(resolved));

        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), anyLong(), eq(NATIVE_ID), any()))
                .thenReturn(Optional.of(resolved));
        service.syncSyncTarget(syncTarget(null, null));

        verify(syncTargetProvider).reconcileSyncTargetIdentity(SYNC_TARGET_ID, NATIVE_ID, REPO_NAME);
    }

    @Test
    void shouldBeginTheReadersProofBeforeRequestingRepositoryMetadata() {
        ReadersRead read = new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 7L, Instant.EPOCH);
        when(syncTargetProvider.beginReadersProof(eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID)))
                .thenReturn(read);

        service.syncSyncTarget(syncTarget(null, null));

        InOrder order = inOrder(syncTargetProvider, repositorySyncService);
        order.verify(syncTargetProvider)
                .beginReadersProof(eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID));
        order.verify(repositorySyncService).syncRepository(SCOPE_ID, REPO_NAME, PROVIDER_ID, NATIVE_ID, read);
        verify(commitMetadataEnrichmentService).enrichCommitMetadata(eq(REPOSITORY_ID), eq(REPO_NAME), eq(SCOPE_ID));
    }

    private Repository readOf(Repository.Visibility visibility, boolean isPrivate) {
        Repository read = new Repository();
        read.setId(REPOSITORY_ID);
        read.setNativeId(NATIVE_ID);
        read.setNameWithOwner(REPO_NAME);
        read.setVisibility(visibility);
        read.setPrivate(isPrivate);
        when(repositorySyncService.syncRepository(eq(SCOPE_ID), eq(REPO_NAME), eq(PROVIDER_ID), eq(NATIVE_ID), any()))
                .thenReturn(Optional.of(read));
        return read;
    }

    private static ListedCollaborator listed(long databaseId) {
        return new ListedCollaborator(
                new GitHubUserDTO(
                        null, databaseId, "login" + databaseId, null, null, null, null, ProviderUser.Type.USER),
                GHRepositoryPermission.READ.name());
    }

    /**
     * A private repository's listing proves this monitor's readers with the read begun just before the listing, and is
     * recorded before the shared mirror changes: a removal in the mirror moves every monitor's generation on.
     */
    @Test
    void shouldProveThePrivateRepositorysReadersBeforeTheMirrorChanges() {
        readOf(Repository.Visibility.PRIVATE, true);
        ReadersRead listingRead = new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 9L, Instant.EPOCH);
        when(syncTargetProvider.beginReadersProof(eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID)))
                .thenReturn(
                        new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 8L, Instant.EPOCH),
                        listingRead);
        when(syncTargetProvider.readersListingDue(eq(SCOPE_ID), eq(SYNC_TARGET_ID), any(), any()))
                .thenReturn(true);
        CollaboratorListing listing = new CollaboratorListing(
                GRANT, CollaboratorListing.Outcome.COMPLETE, List.of(listed(11L), listed(12L)), Instant.now(), 0);
        when(collaboratorSyncService.listCollaborators(SCOPE_ID, REPOSITORY_ID, NATIVE_ID))
                .thenReturn(listing);

        service.syncSyncTarget(syncTarget(null, null));

        InOrder order = inOrder(syncTargetProvider, collaboratorSyncService);
        order.verify(collaboratorSyncService).listCollaborators(SCOPE_ID, REPOSITORY_ID, NATIVE_ID);
        order.verify(syncTargetProvider)
                .recordRepositoryReaders(listingRead, new ReaderListing.Listed(Set.of(11L, 12L)));
        order.verify(collaboratorSyncService).storeCollaborators(REPOSITORY_ID, listing);
        order.verify(syncTargetProvider).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.COLLABORATORS), any());
    }

    @ParameterizedTest(name = "{0} with {1} waits with {2}")
    @CsvSource({
        "RATE_LIMITED,READ,RATE_LIMITED",
        "INCOMPLETE,READ,LISTING_INCOMPLETE",
        "COMPLETE,UNRECOGNIZED,LISTING_INCOMPLETE"
    })
    void shouldWaitWhenTheListingCannotProveAccess(
            CollaboratorListing.Outcome outcome, String permission, ProofReason reason) {
        readOf(Repository.Visibility.PRIVATE, true);
        ReadersRead read = new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 3L, Instant.EPOCH);
        when(syncTargetProvider.beginReadersProof(eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID)))
                .thenReturn(read);
        when(syncTargetProvider.readersListingDue(eq(SCOPE_ID), eq(SYNC_TARGET_ID), any(), any()))
                .thenReturn(true);
        when(collaboratorSyncService.listCollaborators(SCOPE_ID, REPOSITORY_ID, NATIVE_ID))
                .thenReturn(new CollaboratorListing(
                        GRANT,
                        outcome,
                        List.of(new ListedCollaborator(listed(11L).user(), permission)),
                        null,
                        0));

        service.syncSyncTarget(syncTarget(null, null));

        verify(syncTargetProvider).recordRepositoryReaders(read, new ReaderListing.Stopped(reason));
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.COLLABORATORS), any());
        verify(syncTargetProvider, never()).recordRepositoryReaders(eq(read), any(ReaderListing.Listed.class));
    }

    /** Access lost between the metadata read and the listing is a definitive answer, not an incomplete listing. */
    @Test
    void shouldRecordTheRepositoryUnavailableWhenTheListingIsRefused() {
        readOf(Repository.Visibility.PRIVATE, true);
        when(syncTargetProvider.readersListingDue(eq(SCOPE_ID), eq(SYNC_TARGET_ID), any(), any()))
                .thenReturn(true);
        when(collaboratorSyncService.listCollaborators(SCOPE_ID, REPOSITORY_ID, NATIVE_ID))
                .thenReturn(new CollaboratorListing(
                        GRANT, CollaboratorListing.Outcome.REPOSITORY_MISSING, List.of(), null, 0));

        service.syncSyncTarget(syncTarget(null, null));

        verify(syncTargetProvider)
                .recordRepositoryLoss(
                        new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 0, REPOSITORY_READ_AT));
        verify(syncTargetProvider, never()).recordRepositoryReaders(any(), any());
    }

    /**
     * Enterprise members outside the organization read an internal repository, and no listing names them. The listing's
     * own answer decides, not the mirror row.
     */
    @Test
    void shouldNeverProveTheReadersOfAnInternalRepository() {
        readOf(Repository.Visibility.INTERNAL, true);
        ReadersRead read = new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 3L, Instant.EPOCH);
        when(syncTargetProvider.beginReadersProof(eq(SCOPE_ID), eq(SYNC_TARGET_ID), eq(NATIVE_ID), eq(PROVIDER_ID)))
                .thenReturn(read);
        when(syncTargetProvider.readersListingDue(eq(SCOPE_ID), eq(SYNC_TARGET_ID), any(), any()))
                .thenReturn(true);
        when(collaboratorSyncService.listCollaborators(SCOPE_ID, REPOSITORY_ID, NATIVE_ID))
                .thenReturn(new CollaboratorListing(
                        GRANT, CollaboratorListing.Outcome.NOT_LISTABLE, List.of(listed(11L)), Instant.now(), 0));

        service.syncSyncTarget(syncTarget(null, null));

        verify(syncTargetProvider).recordRepositoryReaders(read, new ReaderListing.NotListable());
        verify(syncTargetProvider, never()).recordRepositoryReaders(any(), any(ReaderListing.Listed.class));
    }

    @Test
    void shouldNotListTheReadersOfAPublicRepository() {
        readOf(Repository.Visibility.PUBLIC, false);

        service.syncSyncTarget(syncTarget(null, null));

        verify(syncTargetProvider, never()).readersListingDue(any(), any(), any(), any());
        verify(syncTargetProvider, never()).recordRepositoryReaders(any(), any());
        verify(collaboratorSyncService, never()).listCollaborators(anyLong(), any(), anyLong());
    }

    /** The enrichment brings the people and the text of the commits that the lists store. */
    @Test
    void shouldReadTheCommitsOfPullRequestsBeforeTheEnrichmentAndNotFailWithThem() {
        SyncTarget target = recentlySynced().build();
        doThrow(new IllegalStateException("GitHub gave no data"))
                .when(pullRequestCommitSyncService)
                .readCommits(any(), any(), any());

        assertThat(service.syncSyncTarget(target)).isTrue();

        InOrder order = inOrder(pullRequestSyncService, pullRequestCommitSyncService, commitMetadataEnrichmentService);
        order.verify(pullRequestSyncService).rereadPullRequests(eq(SCOPE_ID), any());
        order.verify(pullRequestCommitSyncService)
                .readCommits(eq(SCOPE_ID), any(), eq(target.lastPullRequestsSyncedAt()));
        order.verify(commitMetadataEnrichmentService).enrichCommitMetadata(any(), any(), any());
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, null);
    }

    @Test
    void shouldSyncIssuesAndPullRequestsWhenRepositoryUpdatedAtUnchanged() {
        // A repo that has completed its initial sync and whose updatedAt has not moved — the state in
        // which a short-circuit on updatedAt would return early and drop new PRs.
        SyncTarget target = syncTarget(null, null);

        boolean result = service.syncSyncTarget(target);

        // The sub-syncs still run rather than being skipped as "repoUnchanged".
        verify(issueSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), any(), any());
        verify(pullRequestSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), any(), any());
        verify(pullRequestSyncService).rereadPullRequests(eq(SCOPE_ID), any());
        assertThat(result).isTrue();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, null);
    }

    @Test
    void shouldStopWhenTheEnrichmentOfCommitsLosesTheSyncRun() {
        var failure = mock(SyncRunLostException.class);
        when(commitMetadataEnrichmentService.enrichCommitMetadata(any(), any(), any()))
                .thenThrow(failure);

        assertThatThrownBy(() -> service.syncSyncTarget(syncTarget(null, null))).isSameAs(failure);
        verify(recentReads, never()).finishRecentRead(eq(SYNC_TARGET_ID), any(), any());
    }

    @Test
    void shouldRecordAFailedEnrichmentWithoutMislabelingProviderSync() {
        var target = syncTarget(null, null);
        when(commitMetadataEnrichmentService.enrichCommitMetadata(any(), any(), any()))
                .thenThrow(new IllegalStateException("Database unavailable"));

        assertThat(service.syncSyncTarget(target)).isFalse();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, "Commit metadata enrichment failed");
    }

    @Test
    void shouldRecordIncompleteIssueSyncAndClearAfterRecovery() {
        SyncTarget target = syncTarget(null, null);
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(
                        new RecentSyncResult(SyncResult.abortedError(1), null),
                        new RecentSyncResult(SyncResult.completed(3), null));

        assertThat(service.syncSyncTarget(target)).isFalse();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, "Issue sync: ABORTED_ERROR");

        assertThat(service.syncSyncTarget(target)).isTrue();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, null);
    }

    @Test
    void shouldContinueIssueSyncAfterCommitBackfillFailsAndClearOnRecovery() {
        SyncTarget target = syncTarget(null, null);
        doThrow(new IllegalStateException("sensitive checkout detail"))
                .doReturn(0)
                .when(commitBackfillService)
                .backfillCommits(any(), any(), any());

        assertThat(service.syncSyncTarget(target)).isFalse();
        verify(recentReads)
                .finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, "Commit backfill failed (IllegalStateException)");

        assertThat(service.syncSyncTarget(target)).isTrue();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, null);
        verify(issueSyncService, times(2)).syncForRepository(any(), any(), any(), any());
    }

    @Test
    void shouldShowARefusedGitAccessBeforeAnErrorThatTheNextSyncCanClear() {
        SyncTarget target = syncTarget(null, null);
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(0), null));
        doThrow(GitFetchFailures.refused(GitRefusal.Reason.GIT_PERMISSION))
                .doThrow(GitFetchFailures.outage())
                .when(commitBackfillService)
                .backfillCommits(any(), any(), any());

        assertThat(service.syncSyncTarget(target)).isFalse();
        verify(recentReads)
                .finishRecentRead(
                        SYNC_TARGET_ID,
                        REPOSITORY_READ_AT,
                        "Could not fetch commits: this connection can use the API but not Git. Check the permission"
                                + " \"Contents: read\"");

        assertThat(service.syncSyncTarget(target)).isFalse();
        verify(recentReads).finishRecentRead(SYNC_TARGET_ID, REPOSITORY_READ_AT, "Issue sync: ABORTED_ERROR");
    }

    /** A list that is not whole can miss the teams of the workspace, so the sync does not count as finished. */
    @Test
    void shouldRecordTheTeamSyncOnlyWhenGitHubListedEveryTeam() {
        when(syncTargetProvider.beginListing(SCOPE_ID, IntegrationKind.GITHUB)).thenReturn(connection);
        when(syncTargetProvider.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(List.of(syncTarget(null, null)));
        when(syncTargetProvider.getSyncMetadata(eq(SCOPE_ID), any()))
                .thenReturn(Optional.of(new SyncMetadata(SCOPE_ID, "Workspace", "acme", null, null, null)));
        when(teamSyncService.syncTeamsForOrganization(SCOPE_ID, "acme"))
                .thenReturn(OptionalInt.empty(), OptionalInt.of(0));

        service.syncAllRepositories(SCOPE_ID, mock(SyncExecutionHandle.class));
        verify(syncTargetProvider, never())
                .updateScopeSyncTimestamp(any(), any(), eq(WorkspaceSyncStates.Part.TEAMS), any());

        service.syncAllRepositories(SCOPE_ID, mock(SyncExecutionHandle.class));
        verify(syncTargetProvider)
                .updateScopeSyncTimestamp(eq(SCOPE_ID), eq(connection), eq(WorkspaceSyncStates.Part.TEAMS), any());
    }

    @Test
    void shouldNotResumeIncrementalSyncFromBackfillCursor() {
        // Mid-backfill state: the backfill's cursor columns hold CREATED_AT-ordered checkpoints.
        SyncTarget target = syncTarget("issue-cursor-created-at-desc", "pr-cursor-created-at-desc");

        service.syncSyncTarget(target);

        // The UPDATED_AT-ordered recent pass starts at the newest item instead of a cursor of another ordering.
        verify(issueSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), isNull(), any());
        verify(pullRequestSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), isNull(), any());
        verify(syncTargetProvider, never()).updateSyncCursor(any(), any(), any());
    }

    @Test
    void shouldNotSkipTheNextJobWhenTheServerClockIsAhead() {
        // The database starts the next job a minute after this read. The server is two minutes ahead.
        Instant readAt = Instant.now().minusSeconds(120);
        when(syncTargetProvider.beginReadersProof(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID))
                .thenReturn(new ReadersRead(SCOPE_ID, SYNC_TARGET_ID, NATIVE_ID, PROVIDER_ID, 0, readAt));

        service.syncSyncTarget(recentlySynced()
                .lastIssuesSyncedAt(null)
                .lastPullRequestsSyncedAt(null)
                .build());

        var issues = ArgumentCaptor.forClass(Instant.class);
        var pulls = ArgumentCaptor.forClass(Instant.class);
        verify(syncTargetProvider).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.ISSUES), issues.capture());
        verify(syncTargetProvider).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.PULL_REQUESTS), pulls.capture());
        var completion = ArgumentCaptor.forClass(Instant.class);
        verify(recentReads).finishRecentRead(eq(SYNC_TARGET_ID), completion.capture(), isNull());
        var completed = recentlySynced()
                .lastFullSyncAt(completion.getValue())
                .lastIssuesSyncedAt(issues.getValue())
                .lastPullRequestsSyncedAt(pulls.getValue())
                .build();
        assertThat(completed.readSince(readAt)).isTrue();
        assertThat(completed.readSince(readAt.plusSeconds(60))).isFalse();
    }

    @Test
    void shouldOpenARecentWindowWhenAPassStopsAtThePageCap() {
        SyncTarget target = syncTarget(null, null);
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(25_000), "cursor-at-cap"));

        service.syncSyncTarget(target);

        var window = ArgumentCaptor.forClass(SyncTargetProvider.RecentWindow.class);
        verify(syncTargetProvider).updateRecentWindow(eq(SYNC_TARGET_ID), eq(SyncCursorKind.ISSUE), window.capture());
        assertThat(window.getValue().resumeCursor()).isEqualTo("cursor-at-cap");
        assertThat(window.getValue().startedAt()).isEqualTo(REPOSITORY_READ_AT);
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.ISSUES), any());
    }

    @Test
    void shouldResumeAnOpenWindowAndKeepItsStartWhenThePassStopsAtTheCapAgain() {
        Instant opened = Instant.parse("2026-11-20T03:00:00Z");
        SyncTarget target = recentlySynced()
                .pullRequestRecentWindow(new SyncTargetProvider.RecentWindow("cursor-1", opened))
                .build();
        when(pullRequestSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(10_000), "cursor-2"));

        service.syncSyncTarget(target);

        verify(pullRequestSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), eq("cursor-1"), any());
        verify(pullRequestSyncService, never()).rereadPullRequests(any(), any());
        verify(pullRequestCommitSyncService, never()).readCommits(any(), any(), any());
        verify(syncTargetProvider)
                .updateRecentWindow(
                        SYNC_TARGET_ID,
                        SyncCursorKind.PULL_REQUEST,
                        new SyncTargetProvider.RecentWindow("cursor-2", opened));
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.PULL_REQUESTS), any());
    }

    @Test
    void shouldMoveTheWatermarkToTheWindowStartAndCloseTheWindowOnceItIsRead() {
        Instant opened = Instant.parse("2026-11-20T03:00:00Z");
        SyncTarget target = recentlySynced()
                .issueRecentWindow(new SyncTargetProvider.RecentWindow("cursor-1", opened))
                .build();

        service.syncSyncTarget(target);

        verify(issueSyncService).syncForRepository(eq(SCOPE_ID), eq(REPOSITORY_ID), eq("cursor-1"), any());
        // The changes after the window opened are newer than its start, so the next run reads them from there.
        verify(syncTargetProvider).updateSyncTimestamp(SYNC_TARGET_ID, SyncType.ISSUES, opened);
        verify(syncTargetProvider).updateRecentWindow(SYNC_TARGET_ID, SyncCursorKind.ISSUE, null);
    }

    @Test
    void shouldCloseAnOpenWindowAndKeepTheWatermarkWhenAResumedPassFails() {
        Instant opened = Instant.parse("2026-11-20T03:00:00Z");
        SyncTarget target = recentlySynced()
                .issueRecentWindow(new SyncTargetProvider.RecentWindow("cursor-github-refuses", opened))
                .build();
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedError(0), null));

        service.syncSyncTarget(target);

        // The next run reads from the newest issue again instead of retrying a cursor GitHub refuses.
        verify(syncTargetProvider).updateRecentWindow(SYNC_TARGET_ID, SyncCursorKind.ISSUE, null);
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.ISSUES), any());
    }

    @Test
    void shouldKeepAnOpenWindowWhenAResumedPassIsRateLimited() {
        Instant opened = Instant.parse("2026-11-20T03:00:00Z");
        SyncTarget target = recentlySynced()
                .issueRecentWindow(new SyncTargetProvider.RecentWindow("cursor-1", opened))
                .build();
        when(issueSyncService.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.abortedRateLimit(40), null));

        service.syncSyncTarget(target);

        verify(syncTargetProvider, never()).updateRecentWindow(eq(SYNC_TARGET_ID), eq(SyncCursorKind.ISSUE), any());
        verify(syncTargetProvider, never()).updateSyncTimestamp(eq(SYNC_TARGET_ID), eq(SyncType.ISSUES), any());
    }
}
