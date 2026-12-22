package de.tum.cit.aet.hephaestus.work.scm.github.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.exception.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlPaginationHelper;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabelConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.label.GitHubLabelProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.math.BigInteger;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import reactor.core.publisher.Mono;

/**
 * GitHub answers after the workspace disconnected or replaced its token. Another workspace still monitors the repository, so its row is still
 * there and only the connection can refuse the answer.
 */
class LateGitHubAnswerIntegrationTest extends BaseIntegrationTest {
    private static final int NUMBER = 42;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private LabelRepository labels;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    private JdbcTemplate jdbc;

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
    private GitHubPullRequestSyncService sync;
    private Repository repository;
    private long workspaceId;

    @BeforeEach
    void repositoryOfTwoWorkspaces() {
        repository = mirror();
        workspaceId = workspaceMonitoring(repository);
        workspaceMonitoring(repository);
        lenient().when(clients.forScope(workspaceId)).thenReturn(client);
        lenient().when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        // The probe for updates gets no usable answer, so the sync reads the page.
        lenient().when(client.documentName(anyString())).thenAnswer(invocation -> mock(RequestSpec.class));
        var properties = context.getBean(GitHubSyncProperties.class);
        var coordinator = context.getBean(GitHubGraphQlSyncCoordinator.class);
        sync = new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                context.getBean(GitHubPullRequestProcessor.class),
                new GitHubClosingIssueClient(clients, properties, new GraphQlPaginationHelper(clients, coordinator)),
                mock(GitHubPullRequestReviewSyncService.class),
                mock(GitHubPullRequestReviewCommentSyncService.class),
                context.getBean(GitHubIssueCommentProcessor.class),
                mock(GitHubIssueCommentSyncService.class),
                sourceWrites,
                properties,
                context.getBean(SyncSchedulerProperties.class),
                context.getBean(GitHubExceptionClassifier.class),
                coordinator);
    }

    @Test
    void shouldStoreThePullRequestAndItsActivityWhileTheWorkspaceIsConnected() {
        answerPageAfter(() -> {});

        sync.syncForRepository(workspaceId, repositoryId(), null, null);

        assertThat(pullRequests.findByRepositoryIdAndNumber(repositoryId(), NUMBER))
                .isPresent();
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(activities()).isOne());
    }

    @Test
    void shouldStoreNoPullRequestPageAndNoActivityWhenTheWorkspaceDisconnectsDuringTheRead() {
        answerPageAfter(this::disconnect);

        assertThatThrownBy(() -> sync.syncForRepository(workspaceId, repositoryId(), null, null))
                .isInstanceOf(ConnectionEndedException.class);

        assertNothingStored();
    }

    @Test
    void shouldStoreNoRefreshedPullRequestWhenTheWorkspaceDisconnectsDuringTheRead() {
        answerAfter(
                this::disconnect,
                "GetPullRequestByNumber",
                "repository.pullRequest",
                GHPullRequest.class,
                pullRequest());

        assertThat(sync.refreshPullRequest(workspaceId, repository, NUMBER)).isFalse();

        assertNothingStored();
    }

    @Test
    void shouldStoreTheLabelsWhileTheConnectionKeepsItsToken() {
        answerLabelsAfter(() -> {});

        assertThat(labelSync().syncLabelsForRepository(workspaceId, repositoryId()))
                .isOne();

        assertThat(labels.findAllByRepository_Id(repositoryId()))
                .extracting(Label::getName)
                .containsExactly("late");
    }

    @Test
    void shouldStoreNoLabelWhenTheTokenIsReplacedDuringTheRead() {
        answerLabelsAfter(this::replaceToken);
        var labelSync = labelSync();

        assertThatThrownBy(() -> labelSync.syncLabelsForRepository(workspaceId, repositoryId()))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(labels.findAllByRepository_Id(repositoryId())).isEmpty();
    }

    private GitHubLabelSyncService labelSync() {
        return new GitHubLabelSyncService(
                repositories,
                clients,
                context.getBean(GitHubLabelProcessor.class),
                sourceWrites,
                labels,
                context.getBean(GitHubSyncProperties.class),
                context.getBean(GitHubExceptionClassifier.class),
                new GraphQlPaginationHelper(clients, context.getBean(GitHubGraphQlSyncCoordinator.class)));
    }

    private void answerLabelsAfter(Runnable event) {
        var label = new GHLabel();
        label.setId("LA_late");
        label.setName("late");
        label.setColor("ededed");
        var page = new GHLabelConnection();
        page.setNodes(List.of(label));
        page.setTotalCount(1);
        page.setPageInfo(lastPage());
        answerAfter(event, "GetRepositoryLabels", "repository.labels", GHLabelConnection.class, page);
    }

    private void assertNothingStored() {
        assertThat(repositories.existsById(repositoryId())).isTrue();
        assertThat(pullRequests.findByRepositoryIdAndNumber(repositoryId(), NUMBER))
                .isEmpty();
        assertThat(activities()).isZero();
    }

    private long activities() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM activity_event WHERE workspace_id = ? AND repository_id = ?",
                Long.class,
                workspaceId,
                repositoryId()));
    }

    private void answerPageAfter(Runnable event) {
        var page = new GHPullRequestConnection();
        page.setNodes(List.of(pullRequest()));
        page.setTotalCount(1);
        page.setPageInfo(lastPage());
        answerAfter(event, "GetRepositoryPullRequests", "repository.pullRequests", GHPullRequestConnection.class, page);
    }

    /** GitHub has read the data when {@code event} runs, and answers after it. */
    private <T> void answerAfter(Runnable event, String document, String path, Class<T> type, T entity) {
        var field = mock(ClientResponseField.class);
        when(field.toEntity(type)).thenReturn(entity);
        var response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(true);
        lenient().when(response.getErrors()).thenReturn(List.of());
        when(response.field(path)).thenReturn(field);
        var spec = mock(RequestSpec.class);
        when(client.documentName(document)).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        when(spec.execute()).thenAnswer(invocation -> {
            event.run();
            return Mono.just(response);
        });
    }

    private void disconnect() {
        connectionLifecycle.disconnect(
                connections.findByWorkspaceId(workspaceId).getFirst(),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategy);
    }

    /** The connection stays active and keeps its row; only its credential is another one. */
    private void replaceToken() {
        var connection = connections.findByWorkspaceId(workspaceId).getFirst();
        connection.setCredentials(new BearerToken("replaced", null), credentials);
        connections.saveAndFlush(connection);
    }

    private long repositoryId() {
        return Objects.requireNonNull(repository.getId());
    }

    private long workspaceMonitoring(Repository monitored) {
        long installationId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String slug = "late-" + UUID.randomUUID();
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, slug)
                        .withSlug(slug),
                installationId);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, monitored.getNameWithOwner(), monitored.getNativeId()));
        return Objects.requireNonNull(workspace.getId());
    }

    private Repository mirror() {
        IdentityProvider gitHub = IdentityProviderFixtures.gitHub(providers);
        String name = "repo-" + UUID.randomUUID();
        var stored = new Repository();
        stored.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        stored.setProviderId(Objects.requireNonNull(gitHub.getId()));
        stored.setName(name);
        stored.setNameWithOwner("late-org/" + name);
        stored.setHtmlUrl("https://github.com/late-org/" + name);
        stored.setDefaultBranch("main");
        stored.setVisibility(Repository.Visibility.PRIVATE);
        stored.setCreatedAt(Instant.now());
        stored.setUpdatedAt(Instant.now());
        stored.setPushedAt(Instant.now());
        return repositories.saveAndFlush(stored);
    }

    private static GHPullRequest pullRequest() {
        var author = new GHUser();
        int authorId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        author.setDatabaseId(authorId);
        author.setLogin("author-" + authorId);
        author.setUrl(URI.create("https://github.com/author-" + authorId));
        author.setAvatarUrl(URI.create("https://github.com/author-" + authorId + ".png"));
        var at = OffsetDateTime.of(2025, 1, 3, 10, 0, 0, 0, ZoneOffset.UTC);
        var pull = new GHPullRequest();
        pull.setId("PR_" + authorId);
        pull.setFullDatabaseId(BigInteger.valueOf(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        pull.setNumber(NUMBER);
        pull.setTitle("Work");
        pull.setState(GHPullRequestState.OPEN);
        pull.setAuthor(author);
        pull.setCreatedAt(at);
        pull.setUpdatedAt(at);
        pull.setBaseRefName("main");
        pull.setHeadRefName("feature");
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefOid("a".repeat(40));
        pull.setUrl(URI.create("https://github.com/late-org/repo/pull/" + NUMBER));
        var comments = new GHIssueCommentConnection();
        comments.setNodes(List.of());
        comments.setTotalCount(0);
        comments.setPageInfo(lastPage());
        pull.setComments(comments);
        var reviews = new GHPullRequestReviewConnection();
        reviews.setNodes(List.of());
        reviews.setTotalCount(0);
        reviews.setPageInfo(lastPage());
        pull.setReviews(reviews);
        var threads = new GHPullRequestReviewThreadConnection();
        threads.setNodes(List.of());
        threads.setTotalCount(0);
        threads.setPageInfo(lastPage());
        pull.setReviewThreads(threads);
        return pull;
    }

    private static GHPageInfo lastPage() {
        var info = new GHPageInfo();
        info.setHasNextPage(false);
        return info;
    }
}
