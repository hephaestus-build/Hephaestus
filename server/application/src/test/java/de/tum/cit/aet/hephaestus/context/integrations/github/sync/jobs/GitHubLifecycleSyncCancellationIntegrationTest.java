package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities.confirm;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.exception.RepositoryNotFoundOnGitProviderException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentRepositoryReads;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentWindow;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncType;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubTokenAccounts;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubHeadCheckRunsReread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.CommitMetadataEnrichmentService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitMetadata;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlTestResponses;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.installation.InstallationRepositoryMonitors;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuedependency.GitHubIssueDependencySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.GitHubIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestCommitSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.subissue.GitHubSubIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.GitHubHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning.GitHubPlanningSync;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.status.GitHubIntegrationSyncRunner;
import de.tum.cit.aet.hephaestus.context.sync.StoredSyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJob;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobRequest;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobService;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobStatus;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobTrigger;
import de.tum.cit.aet.hephaestus.context.sync.SyncJobType;
import de.tum.cit.aet.hephaestus.context.sync.SyncRequests;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunLostException;
import de.tum.cit.aet.hephaestus.context.sync.SyncRunRepository;
import de.tum.cit.aet.hephaestus.context.sync.SyncRuns;
import de.tum.cit.aet.hephaestus.context.sync.SyncTestSchedules;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.concurrent.ConcurrentTaskExecutor;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/** Stored jobs, full repository bodies and row writes; only provider responses are controlled. */
class GitHubLifecycleSyncCancellationIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private OrganizationJobAspect organizationJobs;

    @Autowired
    private ApplicationContext application;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private IssueRepository issueRows;

    @Autowired
    private RepositoryObservationStore observations;

    @Autowired
    private SyncConnections connections;

    @Autowired
    private SyncRequests requests;

    @Autowired
    private SyncRunRepository rows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderLookup identityProviders;

    @Autowired
    private ConnectionRepository connectionRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private ConnectedRepositoryRepository monitorRepository;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private RecentRepositoryReads recentReads;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private SyncJobService jobs;

    @Autowired
    private SyncJobRepository jobRepository;

    @Autowired
    private SyncStatusService status;

    @Autowired
    private GitHubExceptionClassifier exceptionClassifier;

    private final InstallationRepositoryMonitors monitors = mock(InstallationRepositoryMonitors.class);
    private final GitHubRepositorySyncService metadata = mock(GitHubRepositorySyncService.class);
    private final GitHubCommitMetadata githubMetadata = mock(GitHubCommitMetadata.class);
    private final CommitRepository commits = mock(CommitRepository.class);
    private final GitHubIssueSyncService issues = mock(GitHubIssueSyncService.class);
    private final GitHubPullRequestSyncService pullRequests = mock(GitHubPullRequestSyncService.class);
    private GitHubIssueTypeSyncService types = mock(GitHubIssueTypeSyncService.class);
    private final IssueTypeRepository typeRows = mock(IssueTypeRepository.class);
    private final GitHubDeletionSweepService sweep = mock(GitHubDeletionSweepService.class);
    private final GitHubTeamSyncService teams = mock(GitHubTeamSyncService.class);
    private final GitHubGraphQlClientProvider graphQlClients = mock(GitHubGraphQlClientProvider.class);
    private GitHubCollaboratorSyncService collaborators = collaboratorsThatListNoOne();
    private final List<Long> processed = new ArrayList<>();
    private ConnectedRepositoryRepository storedMonitors;
    private RepositoryRepository storedRepositories;
    private IssueRepository storedIssues;
    private SyncRunRepository storedRuns;
    private SyncJobRepository storedJobs;
    private Workspace workspace;
    private Repository first;
    private Repository second;

    @BeforeEach
    void setUp() {
        storedMonitors = fixtureSql.asCaller(monitorRepository);
        storedRepositories = fixtureSql.asCaller(repositoryRepository);
        storedIssues = fixtureSql.asCaller(issueRows);
        storedRuns = fixtureSql.asCaller(rows);
        storedJobs = fixtureSql.asCaller(jobRepository);
        status = fixtureSql.asCaller(status);
        workspace = createWorkspace(
                "github-initial-cancel",
                "Initial cancellation",
                "initial-group",
                AccountType.ORG,
                persistUser("initial-owner"));
        first = repository("initial-group/a", 901L);
        second = repository("initial-group/b", 902L);
        when(metadata.syncRepository(any(), any(), anyLong(), any(), any())).thenAnswer(invocation -> {
            String name = invocation.getArgument(1);
            confirm(observations, invocation.getArgument(4), false);
            return Optional.of(name.equals(first.getNameWithOwner()) ? first : second);
        });
        when(issues.syncForRepository(any(), any(), any(), any())).thenAnswer(invocation -> {
            processed.add(invocation.getArgument(1));
            return new RecentSyncResult(SyncResult.completed(1), null);
        });
        when(pullRequests.syncForRepository(any(), any(), any(), any()))
                .thenReturn(new RecentSyncResult(SyncResult.completed(1), null));
    }

    private void loseJob(Run run) {
        var job = storedRuns
                .findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                        workspace.getId(), run.connection().getId())
                .orElseThrow();
        long id = Objects.requireNonNull(job.getId());
        jdbc.update("UPDATE sync_job SET heartbeat_at = now() - interval '4 minutes' WHERE id = ?", id);
        transactions.executeWithoutResult(status -> assertThat(rows.takeFromLostServer(id, "lost", workspace.getId()))
                .contains(id));
    }

    @Test
    void shouldStopWhenTheJobIsLostDuringACommitRead() {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, old, 0);
        storedMonitors.delete(monitor(second));
        String sha = "a".repeat(40);
        when(githubMetadata.findShasForMetadata(first.getId())).thenReturn(List.of(sha));
        var client = mock(HttpGraphQlClient.class);
        var page = mock(RequestSpec.class);
        when(graphQlClients.forScope(eq(workspace.getId()), any())).thenReturn(client);
        when(client.document(anyString())).thenReturn(page);
        var response = GitHubGraphQlTestResponses.decode("""
                {"data":{"repository":{"commit0":{"oid":"%s","authors":{"nodes":[],"pageInfo":{"hasNextPage":false}}}}}}
                """.formatted(sha));
        when(page.execute()).thenAnswer(invocation -> {
            loseJob(run);
            old.stop();
            return Mono.just(response);
        });

        run.initial();

        verify(page).execute();
        verify(commits, never()).findByShaAndRepositoryId(sha, first.getId());
        var waiting = storedRuns
                .findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                        workspace.getId(), run.connection().getId())
                .orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(waiting.getLost()).isOne();
    }

    @UnboundEntryPoint
    @Test
    void shouldDiscardThePageOfALostJobAndContinueAtItsCursorOnTheNextServer() {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, old, 0);
        long targetId = Objects.requireNonNull(monitor(first).getId());
        fixtureSql
                .asCaller(syncTargets)
                .updateRecentWindow(
                        targetId,
                        SyncCursorKind.ISSUE,
                        new RecentWindow("next-page", Instant.now().minusSeconds(10)));
        var response = new GitHubContent.Data("""
                {"repository":{"issues":{"totalCount":1,
                  "nodes":[{"id":"I_sync","fullDatabaseId":"391001","number":1,"title":"Continued",
                    "state":"OPEN","url":"https://github.com/initial-group/a/issues/1",
                    "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],
                  "pageInfo":{"hasNextPage":false}}}}
                """, List.of());
        var firstRead = new AtomicBoolean(true);
        var content = mock(GitHubContent.class);
        when(content.read(any(), eq("GetRepositoryIssues"), any(), eq(GitHubContent.Waiter.SYNC)))
                .thenAnswer(invocation -> {
                    GitHubContent.Arguments args = invocation.getArgument(2);
                    assertThat(args.text()).containsEntry("after", "next-page");
                    if (firstRead.getAndSet(false)) {
                        loseJob(run);
                        assertThatThrownBy(() -> syncTargets.updateRecentWindow(targetId, SyncCursorKind.ISSUE, null))
                                .isInstanceOf(SyncRunLostException.class);
                        old.stop();
                    }
                    return response;
                });
        var coordinator = new GitHubGraphQlSyncCoordinator(graphQlClients, exceptionClassifier);
        var reader = new GitHubIssueSyncService(
                repositoryRepository,
                readsOf(content),
                application.getBean(GitHubIssuePages.class),
                mock(GitHubIssueCommentSyncService.class),
                sourceWrites,
                application.getBean(GitHubSyncProperties.class),
                application.getBean(SyncSchedulerProperties.class),
                exceptionClassifier,
                coordinator);
        doAnswer(invocation -> reader.syncForRepository(
                        workspace.getId(), first.getId(), invocation.getArgument(2), invocation.getArgument(3)))
                .when(issues)
                .syncForRepository(eq(workspace.getId()), eq(first.getId()), any(), any());

        run.initial();

        var waiting = storedRuns
                .findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                        workspace.getId(), run.connection().getId())
                .orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(waiting.getLost()).isOne();
        verify(pullRequests, never()).syncForRepository(eq(workspace.getId()), eq(first.getId()), any(), any());
        assertThat(storedIssues.findByRepositoryIdAndNumber(first.getId(), 1)).isEmpty();
        assertThat(monitor(first).getIssueRecentCursor()).isEqualTo("next-page");
        assertThat(monitor(first).getIssuesSyncedAt()).isNull();
        assertThat(monitor(first).getRecentSyncError()).isNull();

        server(jobs, run.runner()).tick();

        verify(content, times(2)).read(any(), eq("GetRepositoryIssues"), any(), eq(GitHubContent.Waiter.SYNC));
        assertThat(lastJob(run.connection()).getId()).isEqualTo(waiting.getId());
        assertSuccessful(run);
        assertThat(storedIssues.findByRepositoryIdAndNumber(first.getId(), 1)).isPresent();
        assertThat(monitor(first).getIssueRecentCursor()).isNull();
        assertCompleted(first);
    }

    @UnboundEntryPoint
    @Test
    void shouldContinueOnAnotherServerAfterAnInterruptedRateLimitWait() {
        var stopping = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, stopping, 15);
        when(graphQlClients.isRateLimitCritical(workspace.getId())).thenReturn(true, true, false);
        when(graphQlClients.getRateLimitResetAt(workspace.getId())).thenAnswer(invocation -> {
            stopping.stop();
            Thread.currentThread().interrupt();
            return Instant.now();
        });

        run.initial();

        assertPending(run);
        assertThat(processed).isEmpty();

        server(jobs, run.runner()).tick();

        assertBothCompleted();
        assertSuccessful(run);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRetryAnInterruptedOnlyRepositoryOnAnotherServer(boolean waitingOnly) {
        var stopping = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, stopping, 15);
        storedMonitors.delete(monitor(second));
        doAnswer(invocation -> {
                    stopping.stop();
                    Thread.currentThread().interrupt();
                    return new RecentSyncResult(SyncResult.abortedError(0), null);
                })
                .doAnswer(invocation -> {
                    processed.add(invocation.getArgument(1));
                    return new RecentSyncResult(SyncResult.completed(1), null);
                })
                .when(issues)
                .syncForRepository(any(), any(), any(), any());

        run.start(waitingOnly);

        assertPending(run);
        assertThat(monitor(first).getRecentSyncError()).isNull();

        server(jobs, run.runner()).tick();

        assertThat(processed).containsExactly(first.getId());
        assertCompleted(first);
        assertSuccessful(run);
    }

    @UnboundEntryPoint
    @Test
    void shouldRepeatInterruptedInstallationDiscoveryOnAnotherServer() {
        var stopping = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(true, stopping, 15);
        when(monitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(), run.connection().getId(), 123L, null, true))
                .thenAnswer(invocation -> {
                    stopping.stop();
                    Thread.currentThread().interrupt();
                    return false;
                })
                .thenReturn(true);

        run.initial();

        assertPending(run);
        assertThat(processed).isEmpty();

        server(jobs, run.runner()).tick();

        verify(monitors, times(2))
                .ensureAllInstallationRepositoriesCovered(
                        workspace.getId(), run.connection().getId(), 123L, null, true);
        assertBothCompleted();
        assertSuccessful(run);
    }

    private void assertPending(Run run) {
        assertThat(storedRuns.findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                        workspace.getId(), run.connection().getId()))
                .get()
                .extracting(SyncJob::getStatus)
                .isEqualTo(SyncJobStatus.PENDING);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRepairARepositoryAfterTakeoverWithBothWatermarksSaved(boolean waitingOnly) {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, old, 15);
        storedMonitors.delete(monitor(second));
        doAnswer(invocation -> {
                    loseJob(run);
                    old.stop();
                    syncTargets.updateSyncTimestamp(monitor(first).getId(), SyncType.LABELS, Instant.now());
                    return null;
                })
                .doNothing()
                .when(pullRequests)
                .rereadPullRequests(workspace.getId(), first);

        run.start(waitingOnly);

        assertThat(monitor(first).getIssuesSyncedAt()).isNotNull();
        assertThat(monitor(first).getPullRequestsSyncedAt()).isNotNull();
        verify(pullRequests).rereadPullRequests(workspace.getId(), first);

        server(jobs, run.runner()).tick();

        verify(pullRequests, times(2)).rereadPullRequests(workspace.getId(), first);
        assertCompleted(first);
        assertSuccessful(run);
    }

    @UnboundEntryPoint
    @Test
    void shouldReadTeamsAgainAfterAnInterruptedFirstRead() {
        var stopping = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, stopping, 15);
        when(teams.syncTeamsForOrganization(workspace.getId(), Objects.requireNonNull(workspace.getAccountLogin())))
                .thenAnswer(call -> {
                    stopping.stop();
                    Thread.currentThread().interrupt();
                    return OptionalInt.empty();
                })
                .thenReturn(OptionalInt.of(0));
        run.initial();
        assertPending(run);

        server(jobs, run.runner()).tick();

        verify(teams, times(2))
                .syncTeamsForOrganization(workspace.getId(), Objects.requireNonNull(workspace.getAccountLogin()));
        assertSuccessful(run);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheWarningWhenTheFirstRepositoryWasMissingBeforeTheTakeover() {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, old, 15);
        storedRepositories.delete(first);
        storedRepositories.delete(second);
        var attempts = new ArrayList<String>();
        doAnswer(call -> {
                    String name = call.getArgument(1);
                    attempts.add(name);
                    if (name.equals(attempts.getFirst())) {
                        throw new RepositoryNotFoundOnGitProviderException(name);
                    }
                    loseJob(run);
                    old.stop();
                    syncTargets.updateSyncTimestamp(monitor(first).getId(), SyncType.LABELS, Instant.now());
                    throw new AssertionError("A lost job stored progress");
                })
                .when(metadata)
                .syncRepository(any(), any(), anyLong(), any(), any());
        when(metadata.resolveRepositoryNameById(anyLong(), anyLong()))
                .thenThrow(new RepositoryNotFoundOnGitProviderException("missing"));
        run.start(true);
        assertPending(run);
        boolean firstMissing = first.getNameWithOwner().equals(attempts.getFirst());
        Repository absent = firstMissing ? first : second;
        assertThat(monitor(absent).getUnavailableSince()).isNotNull();
        assertThat(monitor(absent).getRecentSyncError()).isNotNull();

        Repository retry = firstMissing ? second : first;
        Repository available = repository(retry.getNameWithOwner(), retry.getNativeId());
        doAnswer(call -> {
                    confirm(observations, call.getArgument(4), false);
                    return Optional.of(available);
                })
                .when(metadata)
                .syncRepository(any(), eq(available.getNameWithOwner()), anyLong(), any(), any());
        server(jobs, run.runner()).tick();

        verify(metadata).syncRepository(any(), eq(absent.getNameWithOwner()), anyLong(), any(), any());
        assertCompleted(available);
        assertThat(lastJob(run.connection()).getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepACompletedRepositoryWarningAfterTakeover(boolean waitingOnly) {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(false, old, 15);
        when(githubMetadata.findShasForMetadata(anyLong()))
                .thenThrow(new IllegalStateException("First commit read failed"))
                .thenReturn(List.of());
        doAnswer(invocation -> {
                    if (processed.size() == 2) {
                        Repository repository = invocation.getArgument(1);
                        loseJob(run);
                        old.stop();
                        syncTargets.updateSyncTimestamp(monitor(repository).getId(), SyncType.LABELS, Instant.now());
                    }
                    return null;
                })
                .when(pullRequests)
                .rereadPullRequests(eq(workspace.getId()), any());

        run.start(waitingOnly);

        assertThat(processed).hasSize(2);
        Long warned = processed.getFirst();
        Repository warnedRepository = warned.equals(first.getId()) ? first : second;
        assertThat(monitor(warnedRepository).getRecentSyncError()).isEqualTo("Commit metadata enrichment failed");

        server(jobs, run.runner()).tick();

        verify(githubMetadata).findShasForMetadata(warned);
        assertThat(monitor(warnedRepository).getRecentSyncError()).isEqualTo("Commit metadata enrichment failed");
        assertThat(lastJob(run.connection()).getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
    }

    @UnboundEntryPoint
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldContinueOnTheNextServerWithoutReadingTheCompletedRepositoryAgain(boolean app) {
        var stopping = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        // With no cooldown, only the start time of this job keeps the next server from repeating the first read.
        Run run = connect(app, stopping, 0);
        doAnswer(invocation -> {
                    processed.add(invocation.getArgument(1));
                    stopping.stop();
                    return new RecentSyncResult(SyncResult.completed(1), null);
                })
                .when(issues)
                .syncForRepository(any(), any(), any(), any());

        run.initial();

        assertThat(processed).hasSize(1);
        var waiting = storedRuns
                .findFirstByWorkspaceIdAndConnectionIdOrderByCreatedAtDescIdDesc(
                        workspace.getId(), run.connection().getId())
                .orElseThrow();
        assertThat(waiting.getStatus()).isEqualTo(SyncJobStatus.PENDING);
        assertThat(waiting.getHeldBy()).isNull();

        server(jobs, run.runner()).tick();

        assertBothCompleted();
        assertSuccessful(run);
        assertThat(lastJob(run.connection()).getId()).isEqualTo(waiting.getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepCompletedProgressWithoutSuccessfulTimeWhenNextRepositoryIsCancelled(boolean app) {
        Run run = connect(app);
        doAnswer(invocation -> {
                    processed.add(invocation.getArgument(1));
                    requestCancellation(run.connection());
                    return new RecentSyncResult(SyncResult.completed(1), null);
                })
                .when(issues)
                .syncForRepository(any(), any(), any(), any());

        run.initial();

        assertThat(processed).hasSize(1);
        Repository completed = processed.getFirst().equals(first.getId()) ? first : second;
        Repository skipped = completed.getId().equals(first.getId()) ? second : first;
        assertCompleted(completed);
        assertUntouched(skipped);
        assertCancelled(run);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordCancelledWhenRateLimitWaitStopsBeforeRepositoryWork(boolean app) {
        Run run = connect(app);
        AtomicBoolean firstObservation = new AtomicBoolean(true);
        when(graphQlClients.isRateLimitCritical(workspace.getId())).thenAnswer(invocation -> {
            if (firstObservation.getAndSet(false)) {
                requestCancellation(run.connection());
                return true;
            }
            return false;
        });

        run.initial();

        assertThat(processed).isEmpty();
        assertUntouched(first);
        assertUntouched(second);
        assertCancelled(run);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordSuccessfulCompletionWhenAllRepositoriesComplete(boolean app) {
        Run run = connect(app);
        run.initial();

        assertBothCompleted();
        assertThat(lastJob(run.connection()).isCancelRequested()).isFalse();
        assertSuccessful(run);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRecordWarningsAndRecoverWhenFullSyncHasAnIncompleteIssuePhase(boolean app) {
        Run run = connect(app);
        stubIssueOutcome(first, SyncResult.abortedError(0));

        run.initial();

        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertIssuesIncomplete(first);
        assertCompleted(second);
        ConnectedRepository completedSibling = monitor(second);
        SyncJob warning = assertWarnings(run, SyncJobType.INITIAL, SyncJobTrigger.LIFECYCLE);

        stubIssueOutcome(first, SyncResult.completed(1));
        run.initial();

        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId(), first.getId());
        assertCompleted(first);
        assertSameProgress(second, completedSibling);
        assertSuccessfulAfter(run, warning);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldReadWaitingRepositoriesAndRetryOnlyTheIncompleteOneAtTheNextFullRead(boolean app) {
        Run run = connect(app);
        stubIssueOutcome(first, SyncResult.abortedError(0));

        run.runs().sourceAdded(run.connection().toRef());

        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertIssuesIncomplete(first);
        assertCompleted(second);
        assertThat(recentReads.waitingRepositories(
                        workspace.getId(), run.connection().getId(), IntegrationKind.GITHUB, null))
                .isEmpty();
        SyncJob warning = assertWarnings(run, SyncJobType.RECONCILIATION, SyncJobTrigger.SYSTEM);

        stubIssueOutcome(first, SyncResult.completed(1));
        run.initial();

        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId(), first.getId());
        assertCompleted(first);
        assertSuccessfulAfter(run, warning);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldRemainSuccessfulWithoutRepositoryWorkWhenFullSyncTargetsAreInCooldown(boolean app) {
        Run run = connect(app);
        run.initial();

        assertBothCompleted();
        assertSuccessful(run);
        ConnectedRepository completedFirst = monitor(first);
        ConnectedRepository completedSecond = monitor(second);
        SyncJob completed = lastJob(run.connection());

        run.initial();

        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertSameProgress(first, completedFirst);
        assertSameProgress(second, completedSecond);
        assertSuccessfulAfter(run, completed);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepSuccessfulCompletionWhenCancellationArrivesInPostLoopTeamsPhase(boolean app) {
        Run run = connect(app);
        when(teams.syncTeamsForOrganization(workspace.getId(), Objects.requireNonNull(workspace.getAccountLogin())))
                .thenAnswer(invocation -> {
                    requestCancellation(run.connection());
                    return OptionalInt.of(0);
                });

        run.initial();

        assertBothCompleted();
        assertThat(lastJob(run.connection()).isCancelRequested()).isTrue();
        assertSuccessful(run);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepUnreportedFailureWhenCancellationWasRequestedButNoCheckpointStoppedWork(boolean app) {
        Run run = connect(app);
        when(graphQlClients.isRateLimitCritical(workspace.getId())).thenAnswer(invocation -> {
            requestCancellation(run.connection());
            throw new IllegalStateException("Rate budget observation failed");
        });

        run.initial();

        assertThat(processed).isEmpty();
        assertUntouched(first);
        assertUntouched(second);
        SyncJob job = lastJob(run.connection());
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(job.getErrorSummary()).contains("Rate budget observation failed");
        assertThat(status.getStatus(workspace.getId(), run.connection().getId()).lastSuccessfulSyncAt())
                .isEqualTo(run.previousSuccessfulAt());
    }

    @ParameterizedTest
    @CsvSource({"true, false", "true, true", "false, false", "false, true"})
    void shouldStopBeforeRepositoriesWhenTheInstallationFailsOnAnIssueTypePage(boolean missing, boolean later) {
        var content = mock(GitHubContent.class);
        types = issueTypeReader(content);
        Run run = connect(true);
        var firstPage = new GitHubContent.Data("""
                {"organization":{"databaseId":1234,"issueTypes":{
                  "pageInfo":{"hasNextPage":true,"endCursor":"next"},"totalCount":2,
                  "nodes":[{"id":"IT_a","name":"Bug","color":"RED","isEnabled":true}]}}}
                """, List.of());
        when(content.read(any(), eq("GetOrganizationIssueTypes"), any(), any()))
                .thenReturn(later ? firstPage : installationRefusal(missing), installationRefusal(missing));

        run.initial();

        verify(content, times(later ? 2 : 1)).read(any(), eq("GetOrganizationIssueTypes"), any(), any());
        verifyNoInteractions(typeRows, metadata, teams);
        assertUntouched(first);
        assertUntouched(second);
        assertInstallationFailure(run, missing);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldShowTheInstallationFailureInTheScheduledJobAfterBothRepositories(boolean missing) {
        Run run = connect(true);
        when(teams.syncTeamsForOrganization(workspace.getId(), Objects.requireNonNull(workspace.getAccountLogin())))
                .thenThrow(installationFailure(missing));

        run.runs()
                .request(
                        new SyncJobRequest(
                                workspace.getId(),
                                run.connection().getId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.SCHEDULED,
                                null),
                        null);

        assertBothCompleted();
        verifyNoInteractions(sweep);
        assertThat(lastJob(run.connection()).getTrigger()).isEqualTo(SyncJobTrigger.SCHEDULED);
        assertInstallationFailure(run, missing);
    }

    @ParameterizedTest
    @CsvSource({"false,false,false", "false,true,false", "true,false,false", "true,true,false", "true,true,true"})
    void shouldStopOnlyTheOpenReadersProofWhenTheInstallationFailsOnACollaboratorPage(
            boolean missing, boolean sharedWriteFails, boolean lossWriteFails) {
        if (lossWriteFails) {
            syncTargets = mock(SyncTargetProvider.class, delegatesTo(syncTargets));
            doThrow(new CannotAcquireLockException("Repository locked"))
                    .when(syncTargets)
                    .recordRepositoryLoss(any());
        }
        var shared = sharedWriteFails ? mock(RepositoryObservationStore.class) : observations;
        if (sharedWriteFails)
            doThrow(new CannotAcquireLockException("Shared listing locked"))
                    .when(shared)
                    .readersUnlisted(first.getId());
        var content = mock(GitHubContent.class);
        collaborators = new GitHubCollaboratorSyncService(
                repositoryRepository,
                application.getBean(RepositoryCollaboratorRepository.class),
                shared,
                application.getBean(GitHubUserProcessor.class),
                application.getBean(ErasedScmPeople.class),
                sourceWrites,
                readsOf(content));
        Run run = connect(true, jobs, 0);
        storedMonitors.delete(monitor(second));
        var active = monitor(first);
        var other = createWorkspace(
                "other-readers", "Other readers", "other-group", AccountType.ORG, persistUser("other-owner"));
        var connection = new Connection(other.getId(), IntegrationKind.GITHUB, new GitHubAppConfig(124L, null));
        ConnectionFixtures.bindServer(
                connection, Objects.requireNonNull(ensureGitHubProvider().getId()));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connectionRepository.saveAndFlush(connection);
        var sibling = storedMonitors.saveAndFlush(
                connectedRepository(other, connection.getId(), first.getNameWithOwner(), first.getNativeId()));
        for (var monitor : List.of(active, sibling)) {
            var read = syncTargets.beginReadersProof(
                    monitor.getWorkspaceId(), monitor.getId(), first.getNativeId(), first.getServerId());
            syncTargets.recordRepositoryReaders(read, new ReaderListing.Listed(Set.of(11L)));
            assertThat(proof(monitor)).isEqualTo("PROVEN READERS_LISTED");
        }
        transactions.executeWithoutResult(status -> assertThat(
                        observations.readersListed(first.getId(), Instant.now(), first.getReadersGeneration()))
                .isTrue());
        when(content.read(any(), eq("GetRepositoryCollaborators"), any(), any()))
                .thenReturn(installationRefusal(missing));

        run.initial();

        verify(content).read(any(), eq("GetRepositoryCollaborators"), any(), any());
        if (sharedWriteFails) verify(shared).readersUnlisted(first.getId());
        if (lossWriteFails) verify(syncTargets).recordRepositoryLoss(any());
        else assertInstallationFailure(run, missing);
        assertThat(proof(active))
                .isEqualTo(missing && !lossWriteFails ? "FAILED RESOURCE_UNAVAILABLE" : "PENDING LISTING_INCOMPLETE");
        assertThat(proof(sibling)).isEqualTo("PROVEN READERS_LISTED");
        assertThat(jdbc.queryForObject(
                        "SELECT readers_listed_at IS NULL FROM github.repository WHERE id = ?",
                        Boolean.class,
                        first.getId()))
                .isEqualTo(!sharedWriteFails);
    }

    private String proof(ConnectedRepository monitor) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT proof_state || ' ' || proof_reason FROM github.repository_proof WHERE monitor_id = ?",
                String.class,
                monitor.getId()));
    }

    private static RuntimeException installationFailure(boolean missing) {
        return missing
                ? new InstallationNotFoundException(123L)
                : new InstallationRefusedException(123L, new IllegalStateException("fixture"));
    }

    private void assertInstallationFailure(Run run, boolean missing) {
        var job = lastJob(run.connection());
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.FAILED);
        assertThat(job.getErrorSummary())
                .contains(missing ? "Install the GitHub App again" : "Check the installation on GitHub");
        assertThat(status.getStatus(workspace.getId(), run.connection().getId()).lastSuccessfulSyncAt())
                .isEqualTo(run.previousSuccessfulAt());
    }

    @Test
    void shouldPassOnLossOfTheJobDuringAnIssueTypePage() {
        connect(true);
        var lost = mock(SyncRunLostException.class);
        var content = mock(GitHubContent.class);
        var reader = issueTypeReader(content);
        when(content.read(any(), any(), any(), any())).thenThrow(lost);

        assertThatThrownBy(() -> reader.syncIssueTypesForScope(workspace.getId()))
                .isSameAs(lost);
        verifyNoInteractions(typeRows);
    }

    private GitHubIssueTypeSyncService issueTypeReader(GitHubContent content) {
        long id = workspace.getId();
        var scopes = mock(SyncTargetProvider.class);
        when(scopes.getSyncMetadata(eq(id), any()))
                .thenReturn(Optional.of(new SyncTargetProvider.SyncMetadata(id, "Acme", "acme", null, null, null)));
        var links = mock(WorkspaceRoots.Organizations.class);
        when(links.organizationOf(eq(id), any())).thenReturn(Optional.of(7L));
        var org = new Organization();
        org.setNativeId(1234L);
        var organizations = mock(OrganizationRepository.class);
        when(organizations.findById(7L)).thenReturn(Optional.of(org));
        return new GitHubIssueTypeSyncService(
                typeRows,
                organizations,
                links,
                scopes,
                application.getBean(SyncSchedulerProperties.class),
                sourceWrites,
                readsOf(content));
    }

    /** The stored connection fences each read, and only the answers of GitHub are of the test. */
    private GitHubReads readsOf(GitHubContent content) {
        return new GitHubReads(
                application.getBean(RepositorySources.class),
                content,
                application.getBean(GitHubGraphQlConfig.class),
                new GitHubGraphQlSyncCoordinator(graphQlClients, exceptionClassifier));
    }

    private static GitHubContent.Failed installationRefusal(boolean missing) {
        return new GitHubContent.Failed(missing ? new GitHubContent.Missing(123L) : new GitHubContent.Refused(123L));
    }

    @Test
    void shouldCancelWhenTheConnectionEndedDuringDiscovery() {
        Run run = connect(true);
        when(monitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(), run.connection().getId(), 123L, null, true))
                .thenAnswer(call -> {
                    ConnectionFixtures.end(application.getBean(ConnectionLifecycle.class), run.connection());
                    throw installationFailure(true);
                });

        run.initial();

        assertThat(lastJob(run.connection()).getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        verifyNoInteractions(metadata);
    }

    @UnboundEntryPoint
    @Test
    void shouldWaitWhenTheWorkspacePausedDuringDiscoveryAndContinueAfterResume() {
        Run run = connect(true);
        var lifecycle = application.getBean(WorkspaceLifecycleService.class);
        when(monitors.ensureAllInstallationRepositoriesCovered(
                        workspace.getId(), run.connection().getId(), 123L, null, true))
                .thenAnswer(call -> {
                    lifecycle.suspendWorkspace(workspace.getWorkspaceSlug());
                    throw installationFailure(false);
                })
                .thenReturn(true);

        run.initial();

        assertPending(run);
        verifyNoInteractions(metadata);
        fixtureSql.asCaller(lifecycle).resumeWorkspace(workspace.getWorkspaceSlug());
        run.runs().tick();
        assertBothCompleted();
        assertSuccessful(run);
    }

    @Test
    void shouldStoreNeitherFailureNorRepositoryLossAfterAnotherServerTookTheJob() {
        var old = new SyncJobService(jobRepository, rows, connections, requests, transactions);
        Run run = connect(true, old, 0);
        doAnswer(call -> {
                    loseJob(run);
                    old.stop();
                    throw installationFailure(true);
                })
                .when(metadata)
                .syncRepository(any(), any(), anyLong(), any(), any());

        run.initial();

        assertPending(run);
        assertUntouched(first);
        assertUntouched(second);
        assertThat(monitor(first).getUnavailableSince()).isNull();
        assertThat(monitor(second).getUnavailableSince()).isNull();
        verifyNoInteractions(issues, teams);
    }

    private Run connect(boolean app) {
        return connect(app, jobs, 15);
    }

    private Run connect(boolean app, SyncJobService serverJobs, int cooldownMinutes) {
        return fixtureSql.first().bind().call(() -> connected(app, serverJobs, cooldownMinutes));
    }

    private Run connected(boolean app, SyncJobService serverJobs, int cooldownMinutes) {
        ConnectionConfig config = app ? new GitHubAppConfig(123L, null) : new GitHubPatConfig(null);
        Connection connection = new Connection(workspace.getId(), IntegrationKind.GITHUB, config);
        ConnectionFixtures.bindServer(
                connection, Objects.requireNonNull(ensureGitHubProvider().getId()));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(900L, AccountType.ORG, "initial-group", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection = connectionRepository.saveAndFlush(connection);
        for (var repository : List.of(first, second)) {
            storedMonitors.saveAndFlush(connectedRepository(
                    workspace, connection.getId(), repository.getNameWithOwner(), repository.getNativeId()));
        }
        assertThat(syncTargets.getSyncTargetsForScope(workspace.getId(), IntegrationKind.GITHUB))
                .hasSize(2);
        new StoredSyncJob(requests, jobs, transactions)
                .run(
                        new SyncJobRequest(
                                workspace.getId(),
                                connection.getId(),
                                IntegrationKind.GITHUB,
                                SyncJobType.RECONCILIATION,
                                SyncJobTrigger.MANUAL,
                                null),
                        handle -> {});
        Instant previousSuccessfulAt = Objects.requireNonNull(
                status.getStatus(workspace.getId(), connection.getId()).lastSuccessfulSyncAt());

        SyncSchedulerProperties properties = new SyncSchedulerProperties(
                7,
                "0 0 3 * * *",
                cooldownMinutes,
                new SyncSchedulerProperties.BackfillProperties(false, 50, 100, 60),
                new SyncSchedulerProperties.FilterProperties(Set.of()));
        var labels = mock(GitHubLabelSyncService.class);
        when(labels.syncLabelsForRepository(any(), any())).thenReturn(SyncResult.completed(0));
        var milestones = mock(GitHubMilestoneSyncService.class);
        when(milestones.syncMilestonesForRepository(any(), any())).thenReturn(SyncResult.completed(0));
        GitHubDataSyncService service = new GitHubDataSyncService(
                properties,
                identityProviders,
                syncTargets,
                recentReads,
                mock(WorkspaceOrganizationMembershipAdapter.class),
                repositoryRepository,
                labels,
                milestones,
                issues,
                mock(GitHubIssueDependencySyncService.class),
                types,
                mock(GitHubSubIssueSyncService.class),
                pullRequests,
                mock(GitHubPullRequestCommitSyncService.class),
                teams,
                mock(GitHubOrganizationSyncService.class),
                metadata,
                collaborators,
                mock(GitHubCommitBackfillService.class),
                new CommitMetadataEnrichmentService(
                        commits,
                        githubMetadata,
                        mock(PullRequestRepository.class),
                        mock(GitActors.class),
                        graphQlClients,
                        new GitHubGraphQlSyncCoordinator(graphQlClients, exceptionClassifier),
                        exceptionClassifier,
                        sourceWrites,
                        mock(ErasedCommitActors.class)),
                exceptionClassifier,
                mock(GitHubTokenAccounts.class),
                graphQlClients,
                sourceWrites);
        when(monitors.ensureAllInstallationRepositoriesCovered(workspace.getId(), connection.getId(), 123L, null, true))
                .thenReturn(true);
        var scope = new GitHubScopeSync(
                syncTargets,
                application.getBean(SyncContextProvider.class),
                monitors,
                service,
                sweep,
                mock(GitHubSubIssueSyncService.class),
                types,
                mock(GitHubIssueDependencySyncService.class),
                teams,
                graphQlClients,
                mock(GitHubHeadCheckRunsReread.class),
                sourceWrites);
        var runner = new GitHubIntegrationSyncRunner(
                service,
                scope,
                syncTargets,
                recentReads,
                mock(GitHubHistoricalBackfillService.class),
                properties,
                mock(GitHubPlanningSync.class));
        return new Run(fixtureSql.first(), connection, server(serverJobs, runner), runner, previousSuccessfulAt);
    }

    private SyncRuns server(SyncJobService serverJobs, GitHubIntegrationSyncRunner runner) {
        var scheduled = new AspectJProxyFactory(new SyncRuns(
                serverJobs,
                rows,
                jobRepository,
                connections,
                requests,
                transactions,
                new ConcurrentTaskExecutor(Runnable::run),
                SyncTestSchedules.of(connections, Map.of(IntegrationKind.GITHUB, runner))));
        scheduled.setProxyTargetClass(true);
        // The pass of the schedule selects its organizations itself.
        scheduled.addAspect(organizationJobs);
        return scheduled.getProxy();
    }

    private record Run(
            OrganizationContext organization,
            Connection connection,
            SyncRuns runs,
            GitHubIntegrationSyncRunner runner,
            Instant previousSuccessfulAt) {
        void start(boolean waitingOnly) {
            if (waitingOnly) organization.bind().run(() -> runs.sourceAdded(connection.toRef()));
            else initial();
        }

        void initial() {
            organization
                    .bind()
                    .run(() -> runs.request(
                            new SyncJobRequest(
                                    connection.getWorkspaceId(),
                                    connection.getId(),
                                    IntegrationKind.GITHUB,
                                    SyncJobType.INITIAL,
                                    SyncJobTrigger.LIFECYCLE,
                                    null),
                            null));
        }
    }

    private void stubIssueOutcome(Repository repository, SyncResult result) {
        doAnswer(invocation -> {
                    Long repositoryId = invocation.getArgument(1);
                    processed.add(repositoryId);
                    return new RecentSyncResult(
                            repositoryId.equals(repository.getId()) ? result : SyncResult.completed(1), null);
                })
                .when(issues)
                .syncForRepository(any(), any(), any(), any());
    }

    private Repository repository(String name, long nativeId) {
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setServerId(Objects.requireNonNull(ensureGitHubProvider().getId()));
        repository.setName(name.substring(name.lastIndexOf('/') + 1));
        repository.setNameWithOwner(name);
        repository.setHtmlUrl("https://github.com/" + name);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        return storedRepositories.saveAndFlush(repository);
    }

    private void requestCancellation(Connection connection) {
        SyncJob active = storedJobs
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByCreatedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.ACTIVE)
                .orElseThrow();
        jobs.requestCancel(workspace.getId(), Objects.requireNonNull(active.getId()));
    }

    private SyncJob lastJob(Connection connection) {
        return storedJobs
                .findFirstByWorkspaceIdAndConnectionIdAndStatusInOrderByFinishedAtDesc(
                        workspace.getId(), connection.getId(), SyncJobStatus.TERMINAL)
                .orElseThrow();
    }

    private void assertCancelled(Run run) {
        SyncJob job = lastJob(run.connection());
        assertThat(job.isCancelRequested()).isTrue();
        assertThat(job.getErrorSummary()).isNull();
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.CANCELLED);
        assertThat(status.getStatus(workspace.getId(), run.connection().getId()).lastSuccessfulSyncAt())
                .isEqualTo(run.previousSuccessfulAt());
    }

    private void assertSuccessful(Run run) {
        SyncJob job = lastJob(run.connection());
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED);
        assertThat(job.getErrorSummary()).isNull();
        assertThat(status.getStatus(workspace.getId(), run.connection().getId()).lastSuccessfulSyncAt())
                .isEqualTo(job.getFinishedAt())
                .isAfter(run.previousSuccessfulAt());
    }

    private SyncJob assertWarnings(Run run, SyncJobType type, SyncJobTrigger trigger) {
        SyncJob job = lastJob(run.connection());
        assertThat(job.getType()).isEqualTo(type);
        assertThat(job.getTrigger()).isEqualTo(trigger);
        assertThat(job.getStatus()).isEqualTo(SyncJobStatus.SUCCEEDED_WITH_WARNINGS);
        assertThat(job.isCancelRequested()).isFalse();
        assertThat(job.getErrorSummary()).isNull();
        assertThat(job.getProgress())
                .containsEntry("phase", "repositories")
                .containsEntry("currentStep", "Repository refresh did not complete.")
                .containsEntry("currentRepository", first.getNameWithOwner());
        assertThat(status.getStatus(workspace.getId(), run.connection().getId()).lastSuccessfulSyncAt())
                .isEqualTo(job.getFinishedAt())
                .isAfter(run.previousSuccessfulAt());
        return job;
    }

    private void assertSuccessfulAfter(Run run, SyncJob previousJob) {
        assertSuccessful(run);
        SyncJob job = lastJob(run.connection());
        assertThat(job.getId()).isNotEqualTo(previousJob.getId());
        assertThat(job.getType()).isEqualTo(SyncJobType.INITIAL);
        assertThat(job.getTrigger()).isEqualTo(SyncJobTrigger.LIFECYCLE);
        assertThat(job.getFinishedAt()).isAfter(Objects.requireNonNull(previousJob.getFinishedAt()));
    }

    private void assertBothCompleted() {
        assertThat(processed).containsExactlyInAnyOrder(first.getId(), second.getId());
        assertCompleted(first);
        assertCompleted(second);
    }

    private void assertCompleted(Repository repository) {
        ConnectedRepository monitor = monitor(repository);
        assertThat(monitor)
                .extracting(
                        ConnectedRepository::getRepositorySyncedAt,
                        ConnectedRepository::getIssuesSyncedAt,
                        ConnectedRepository::getPullRequestsSyncedAt)
                .doesNotContainNull();
        assertThat(monitor.getRepositoryVisibilityConfirmedAt()).isNull();
        assertThat(monitor.getPublicObservationAt()).isNull();
        assertThat(monitor.getSyncErrorSummary()).isNull();
    }

    private void assertIssuesIncomplete(Repository repository) {
        ConnectedRepository monitor = monitor(repository);
        assertThat(monitor)
                .extracting(ConnectedRepository::getRepositorySyncedAt, ConnectedRepository::getPullRequestsSyncedAt)
                .doesNotContainNull();
        assertThat(monitor.getRepositoryVisibilityConfirmedAt()).isNull();
        assertThat(monitor.getPublicObservationAt()).isNull();
        assertThat(monitor.getIssuesSyncedAt()).isNull();
        assertThat(monitor.getRecentSyncError()).isEqualTo("Issue sync: ABORTED_ERROR");
        assertThat(monitor.getHistoricalBackfillSyncError()).isNull();
        assertThat(monitor.getSyncErrorSummary()).isEqualTo("Issue sync: ABORTED_ERROR");
    }

    private void assertSameProgress(Repository repository, ConnectedRepository previous) {
        ConnectedRepository monitor = monitor(repository);
        assertThat(monitor)
                .extracting(
                        ConnectedRepository::getRepositorySyncedAt,
                        ConnectedRepository::getRepositoryVisibilityConfirmedAt,
                        ConnectedRepository::getIssuesSyncedAt,
                        ConnectedRepository::getPullRequestsSyncedAt,
                        ConnectedRepository::getCollaboratorsSyncedAt,
                        ConnectedRepository::getLabelsSyncedAt,
                        ConnectedRepository::getMilestonesSyncedAt)
                .containsExactly(
                        previous.getRepositorySyncedAt(),
                        previous.getRepositoryVisibilityConfirmedAt(),
                        previous.getIssuesSyncedAt(),
                        previous.getPullRequestsSyncedAt(),
                        previous.getCollaboratorsSyncedAt(),
                        previous.getLabelsSyncedAt(),
                        previous.getMilestonesSyncedAt());
        assertThat(monitor.getSyncErrorSummary()).isNull();
    }

    private void assertUntouched(Repository repository) {
        ConnectedRepository monitor = monitor(repository);
        assertThat(monitor)
                .extracting(
                        ConnectedRepository::getRepositorySyncedAt,
                        ConnectedRepository::getRepositoryVisibilityConfirmedAt,
                        ConnectedRepository::getIssuesSyncedAt,
                        ConnectedRepository::getPullRequestsSyncedAt)
                .containsOnlyNulls();
        assertThat(monitor.getSyncErrorSummary()).isNull();
    }

    private ConnectedRepository monitor(Repository repository) {
        return storedMonitors.findByWorkspaceId(workspace.getId()).stream()
                .filter(candidate -> candidate.getNameWithOwner().equals(repository.getNameWithOwner()))
                .findFirst()
                .orElseThrow();
    }

    /** The collaborator service as a sync of a repository with no collaborators finds it: a complete, empty listing. */
    private static GitHubCollaboratorSyncService collaboratorsThatListNoOne() {
        GitHubCollaboratorSyncService collaborators = mock(GitHubCollaboratorSyncService.class);
        when(collaborators.listCollaborators(anyLong(), any(), anyLong()))
                .thenReturn(new CollaboratorListing(
                        new SourceGrant(1L, new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, 0L)),
                        CollaboratorListing.Outcome.COMPLETE,
                        List.of(),
                        Instant.now(),
                        0));
        return collaborators;
    }
}
