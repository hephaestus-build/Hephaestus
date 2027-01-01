package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestPages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGitHub;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitHubIssueBackfillReplayIntegrationTest extends BaseIntegrationTest {
    private static final Instant VERSION = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    private GitHubTimelineRecorder timelineRecorder;

    @Autowired
    private ApplicationContext application;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private GitHubCalls gitHub;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final GitHubBackfillRepair repair = mock(GitHubBackfillRepair.class);

    private GitHubHistoricalBackfillService service() {
        return service(mock(GitHubPullRequestProcessor.class));
    }

    private GitHubHistoricalBackfillService service(GitHubPullRequestProcessor pullRequests) {
        return new GitHubHistoricalBackfillService(
                mock(SyncTargetProvider.class),
                application.getBean(SyncSchedulerProperties.class),
                application.getBean(GitHubSyncProperties.class),
                clients,
                new GitHubIssuePages(
                        application.getBean(GitHubIssueProcessor.class),
                        timelineRecorder,
                        mock(GitHubIssueCommentProcessor.class)),
                new GitHubPullRequestPages(
                        pullRequests,
                        timelineRecorder,
                        mock(GitHubClosingIssueClient.class),
                        mock(GitHubIssueCommentProcessor.class),
                        mock(GitHubIssueCommentSyncService.class),
                        mock(GitHubPullRequestReviewProcessor.class),
                        mock(GitHubPullRequestReviewSyncService.class),
                        mock(GitHubPullRequestReviewCommentSyncService.class),
                        mock(PullRequestRepository.class),
                        SourceWritesFixture.over(application.getBean(TransactionTemplate.class)),
                        application.getBean(GitHubExceptionClassifier.class)),
                mock(GitHubPullRequestReviewSyncService.class),
                mock(GitHubPullRequestReviewCommentSyncService.class),
                mock(GitHubIssueCommentSyncService.class),
                mock(PullRequestRepository.class),
                repositories,
                SourceWritesFixture.over(application.getBean(TransactionTemplate.class)),
                Runnable::run,
                repair);
    }

    /** The scheduler runs the pass in the workspace of its target. */
    private static boolean backfill(GitHubHistoricalBackfillService service, SyncTarget target) {
        return OrganizationJobs.workspace(target.scopeId())
                .call(() -> service.backfillRepository(target, 1, BackfillPageObserver.NOOP));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldKeepATiedWebhookWriteThatCommittedDuringTheBackfillRequest(boolean writeDuringRequest) {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("backfill-" + UUID.randomUUID()));
        var provider = IdentityProviderFixtures.gitHub(providers);
        var repository = repository(Objects.requireNonNull(workspace.getAccountLogin()));
        var savedRepository = repositories.saveAndFlush(repository);
        var issue = new Issue();
        issue.setNativeId(repository.getNativeId());
        issue.setServerId(Objects.requireNonNull(provider.getId()));
        issue.setRepository(savedRepository);
        issue.setNumber(1);
        issue.setState(GitHubWork.State.OPEN);
        issue.setTitle("Stored title");
        issue.setCreatedAt(VERSION);
        issue.setUpdatedAt(VERSION);
        issue.setLastSyncAt(Instant.now().minusSeconds(60));
        var stored = issues.saveAndFlush(issue);
        var target = SyncTargetTestBuilder.syncTarget()
                .id(savedRepository.getId())
                .scopeId(workspace.getId())
                .repositoryNameWithOwner(savedRepository.getNameWithOwner())
                .build();
        when(repair.findRepository(target)).thenReturn(Optional.of(savedRepository));
        var requests = new AtomicInteger();
        var client = ScriptedGitHub.answering(
                GitHubCallsFixture.ofToken(gitHub, "test").graphQl(Duration.ofSeconds(30)),
                request -> Mono.fromSupplier(() -> {
                    boolean issuePage = requests.getAndIncrement() == 0;
                    if (issuePage && writeDuringRequest) {
                        stored.setTitle("Webhook title");
                        stored.setLastSyncAt(Instant.now());
                        issues.saveAndFlush(stored);
                    }
                    String body = issuePage ? """
                            {"data":{"repository":{"issues":{"totalCount":1,
                              "nodes":[{"id":"I_backfill","fullDatabaseId":"%s","number":1,
                                "title":"Provider title","body":"Provider body","state":"OPEN",
                                "url":"https://github.com/example/project/issues/1",
                                "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-01T00:00:00Z"}],
                              "pageInfo":{"hasNextPage":false}}}}}
                            """.formatted(stored.getNativeId()) : """
                            {"data":{"repository":{"pullRequests":{"totalCount":0,"nodes":[],
                              "pageInfo":{"hasNextPage":false}}}}}
                            """;
                    return ClientResponse.create(HttpStatus.OK)
                            .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                            .body(body)
                            .build();
                }));
        when(clients.forConnection(eq(workspace.getId()), any(), any())).thenReturn(client);

        assertThat(backfill(service(), target)).isTrue();

        var actual = issues.findById(stored.getId()).orElseThrow();
        assertThat(actual.getTitle()).isEqualTo(writeDuringRequest ? "Webhook title" : "Provider title");
        assertThat(actual.getUpdatedAt()).isEqualTo(VERSION);
    }

    @Test
    void shouldKeepPendingChecksWhenTheHistoryPageHasARollupError() {
        var workspace = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("backfill-" + UUID.randomUUID()));
        var repository = repositories.saveAndFlush(repository(Objects.requireNonNull(workspace.getAccountLogin())));
        var target = SyncTargetTestBuilder.syncTarget()
                .id(repository.getId())
                .scopeId(workspace.getId())
                .repositoryNameWithOwner(repository.getNameWithOwner())
                .build();
        when(repair.findRepository(target)).thenReturn(Optional.of(repository));
        var pulls = application.getBean(PullRequestRepository.class);
        String head = "b".repeat(40);
        var pull = new PullRequest();
        pull.setRepository(repository);
        pull.setServerId(repository.getServerId());
        pull.setNativeId(repository.getNativeId());
        pull.setNumber(1);
        pull.setState(GitHubWork.State.OPEN);
        pull.setTitle("Stored title");
        pull.setCreatedAt(VERSION);
        pull.setUpdatedAt(VERSION);
        pull.setHeadRefOid(head);
        pull.observeHeadChecks(head, CheckState.PENDING, true);
        var stored = pulls.saveAndFlush(pull);

        String page = """
                {"errors":[{"message":"Unavailable","type":"FORBIDDEN",
                  "path":["repository","pullRequests","nodes",0,"commits","nodes",0,"commit","statusCheckRollup"]}],
                 "data":{"repository":{"pullRequests":{"totalCount":1,"nodes":[
                   {"id":"PR_backfill","fullDatabaseId":"%s","number":1,"title":"Updated title","state":"OPEN",
                    "createdAt":"2026-01-01T00:00:00Z","updatedAt":"2026-01-02T00:00:00Z","headRefOid":"%s",
                    "commits":{"totalCount":3,"nodes":[{"commit":{"oid":"%s","statusCheckRollup":null}}]}}],
                   "pageInfo":{"hasNextPage":false}}}}}
                """.formatted(stored.getNativeId(), head, head);
        var requests = new AtomicInteger();
        var client = ScriptedGitHub.answering(
                GitHubCallsFixture.ofToken(gitHub, "test").graphQl(Duration.ofSeconds(30)),
                request -> Mono.fromSupplier(() -> ClientResponse.create(HttpStatus.OK)
                        .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                        .body(requests.getAndIncrement() == 0 ? """
                                {"data":{"repository":{"issues":{"totalCount":0,"nodes":[],
                                  "pageInfo":{"hasNextPage":false}}}}}
                                """ : page)
                        .build()));
        when(clients.forConnection(eq(workspace.getId()), any(), any())).thenReturn(client);

        assertThat(backfill(service(application.getBean(GitHubPullRequestProcessor.class)), target))
                .isTrue();

        var updated = pulls.findById(stored.getId()).orElseThrow();
        assertThat(updated.getTitle()).isEqualTo("Updated title");
        assertThat(updated.getHeadCheckState()).isEqualTo(CheckState.PENDING);
    }

    @Test
    void shouldExpireOldWorkAndKeepRecentWorkWhenTheBackfillFindsIt() {
        long installation = Integer.toUnsignedLong(UUID.randomUUID().hashCode());
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, "backfill-" + UUID.randomUUID()),
                installation);
        var repository = repositories.saveAndFlush(repository(Objects.requireNonNull(workspace.getAccountLogin())));
        monitors.saveAndFlush(connectedRepository(workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var target = SyncTargetTestBuilder.syncTarget()
                .id(repository.getId())
                .scopeId(workspace.getId())
                .repositoryNameWithOwner(repository.getNameWithOwner())
                .build();
        when(repair.findRepository(target)).thenReturn(Optional.of(repository));
        var old = Instant.now().minus(Duration.ofDays(90)).truncatedTo(ChronoUnit.SECONDS);
        var recent = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        var requests = new AtomicInteger();
        var client = ScriptedGitHub.answering(
                GitHubCallsFixture.ofToken(gitHub, "test").graphQl(Duration.ofSeconds(30)),
                request -> Mono.fromSupplier(() -> ClientResponse.create(HttpStatus.OK)
                        .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                        .body(
                                requests.getAndIncrement() == 0
                                        ? found("issues", repository, 0, old, recent, "")
                                        : found("pullRequests", repository, 2, old, recent, """
                                                ,"headRefName":"topic","baseRefName":"main",
                                                "headRefOid":"%s","baseRefOid":"%s"
                                                """.formatted(
                                                        "b".repeat(40), "a".repeat(40))))
                        .build()));
        when(clients.forConnection(eq(workspace.getId()), any(), any())).thenReturn(client);

        assertThat(backfill(service(application.getBean(GitHubPullRequestProcessor.class)), target))
                .isTrue();

        assertThat(PostgreSQLTestContainer.ownerJdbc().queryForList("""
                        SELECT w.number || ' ' || e.name || ' ' || (e.state = 'EXPIRED') FROM review_occasion e
                        JOIN item i ON i.workspace_id = e.workspace_id AND i.id = e.item_id
                        JOIN (SELECT server_id,native_id,number,'github.issue' AS kind FROM github.issue
                              UNION ALL SELECT server_id,native_id,number,'github.pull_request' FROM github.pull_request) w
                            ON w.kind=i.kind AND w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                        WHERE e.workspace_id = ?
                        """, String.class, workspace.getId()))
                .containsExactlyInAnyOrder(
                        "1 github.issue.opened true",
                        "2 github.issue.opened false",
                        "3 github.pull_request.opened true",
                        "4 github.pull_request.opened false");
    }

    private Repository repository(String owner) {
        var repository = new Repository();
        repository.setNativeId(Integer.toUnsignedLong(UUID.randomUUID().hashCode()));
        repository.setServerId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        repository.setName("project");
        repository.setNameWithOwner(owner + "/project");
        repository.setHtmlUrl("https://github.com/" + repository.getNameWithOwner());
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(VERSION);
        repository.setUpdatedAt(VERSION);
        return repository;
    }

    /** One page with an old and a recent open entry, numbered after {@code before}. */
    private static String found(
            String connection, Repository repository, int before, Instant old, Instant recent, String more) {
        String node = """
                {"id":"N_%1$d","fullDatabaseId":"%1$d","number":%2$d,"title":"Found work","body":"Words",
                 "state":"OPEN","url":"https://github.com/example/project/issues/%2$d",
                 "createdAt":"%3$s","updatedAt":"%3$s"%4$s}
                """;
        long id = repository.getNativeId() * 10 + before;
        return """
                {"data":{"repository":{"%s":{"totalCount":2,"nodes":[%s,%s],"pageInfo":{"hasNextPage":false}}}}}
                """.formatted(
                        connection,
                        node.formatted(id + 1, before + 1, old, more),
                        node.formatted(id + 2, before + 2, recent, more));
    }
}
