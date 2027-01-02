package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITHUB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture.answer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTarget;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubTestEntities;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewCommentState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssuePages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubDiscussionReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestPages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.BackfillPageObserver;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.GitHubBackfillRepair;
import de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.backfill.GitHubHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.AdditionalAnswers;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Pageable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real sync and the real capture, with only the provider stubbed: what the mirror holds and what capture says about
 * it when a list was not read to its end.
 */
class PartialDiscussionMirrorIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    private static final int NUMBER = 42;
    private static final OffsetDateTime AT = OffsetDateTime.of(2025, 1, 3, 10, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    private GitHubTimelineRecorder timelineRecorder;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityProviderRepository providers;

    // A plain mock, not a @MockitoBean: the services below are built over it, so the shared context stays unchanged.
    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final GitHubContent content = mock(GitHubContent.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
    // Answers the reads of a discussion, which go through the client of the application.
    private final MockWebServer gitHub = new MockWebServer();
    private GitHubPullRequestSyncService sync;
    private GitHubPullRequestReviewCommentSyncService reviewComments;
    private GitHubHistoricalBackfillService backfill;
    // The processor of the application. A test reads from it with what each comment was stored.
    private GitHubIssueCommentProcessor comments;
    private SyncTargetProvider targets;
    private final AtomicBoolean critical = new AtomicBoolean();
    // Whether a transaction was open each time GitHub was asked for the rest of a list.
    private final List<Boolean> askedInTransaction = new ArrayList<>();
    private long workspaceId;
    private long repositoryId;
    private long serverId;
    private long monitorId;
    /**
     * Each test takes the next 20,000 native ids, because its rows stay. The range starts high to keep away from the ids
     * of other tests, and below 2^31, because a {@code databaseId} of GitHub is a 32-bit integer.
     */
    private static final AtomicLong BASES = new AtomicLong(2_100_000_000L);

    private static long base;
    private String repositoryName = "";

    @BeforeEach
    void startGitHub() throws IOException {
        gitHub.start(InetAddress.getLoopbackAddress(), 0);
    }

    @AfterEach
    void stopGitHub() {
        gitHub.close();
    }

    @BeforeEach
    void repositoryAndProvider() {
        String unique = UUID.randomUUID().toString();
        long installation = (unique.hashCode() & 0x7fffffffL) + 1L;
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installation, "partial-" + unique),
                installation);
        workspaceId = Objects.requireNonNull(workspace.getId());
        WorkFixtures.registerServer(workspaceId, WorkspaceTestFixtures.connectionOf(workspace));
        // The workspace's own connection names this provider, and the backfill finds repositories through it.
        serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        base = BASES.getAndAdd(20_000L);
        String name = "partial/" + unique;
        repositoryName = name;
        repositoryId = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO github.repository(native_id,server_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo','PUBLIC') RETURNING id
                """, Long.class, base, serverId, name));
        var monitor = connectedRepository(workspace, name, base);
        monitorId = Objects.requireNonNull(monitors.saveAndFlush(monitor).getId());

        when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        when(clients.forConnection(eq(workspaceId), any(), any())).thenReturn(client);
        lenient().when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        lenient().when(clients.isRateLimitCritical(workspaceId)).thenAnswer(invocation -> critical.get());
        lenient().when(client.documentName(anyString())).thenAnswer(invocation -> mock(RequestSpec.class));
        wireServicesOverTheStubbedProvider();
    }

    private void wireServicesOverTheStubbedProvider() {
        comments = mock(
                GitHubIssueCommentProcessor.class,
                AdditionalAnswers.delegatesTo(context.getBean(GitHubIssueCommentProcessor.class)));
        var properties = context.getBean(GitHubSyncProperties.class);
        var classifier = new GitHubExceptionClassifier(metrics);
        var coordinator = new GitHubGraphQlSyncCoordinator(clients, classifier);
        var repositories = context.getBean(RepositoryRepository.class);
        var reads = GitHubRepositoryPagesFixture.reads(content, coordinator);
        var closingIssues = new GitHubClosingIssueClient(reads);
        var reviews = transactional(
                GitHubPullRequestReviewSyncService.class,
                new GitHubPullRequestReviewSyncService(
                        context.getBean(GitHubPullRequestReviewProcessor.class),
                        classifier,
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager)),
                        reads));
        reviewComments = transactional(
                GitHubPullRequestReviewCommentSyncService.class,
                new GitHubPullRequestReviewCommentSyncService(
                        threads,
                        context.getBean(GitHubPullRequestReviewCommentProcessor.class),
                        context.getBean(GitHubUserProcessor.class),
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager)),
                        reads));
        var issueComments = transactional(
                GitHubIssueCommentSyncService.class,
                new GitHubIssueCommentSyncService(
                        comments,
                        repositories,
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager)),
                        reads));
        var transactions = new TransactionTemplate(transactionManager);
        var pages = new GitHubPullRequestPages(
                context.getBean(GitHubPullRequestProcessor.class),
                timelineRecorder,
                closingIssues,
                comments,
                issueComments,
                context.getBean(GitHubPullRequestReviewProcessor.class),
                reviews,
                reviewComments,
                pullRequests,
                SourceWritesFixture.over(transactions),
                classifier);
        sync = new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                context.getBean(GitHubPullRequestProcessor.class),
                timelineRecorder,
                closingIssues,
                pages,
                SourceWritesFixture.over(transactions),
                properties,
                context.getBean(SyncSchedulerProperties.class),
                classifier,
                coordinator,
                reads);
        var settings = context.getBean(SyncSchedulerProperties.class);
        var scheduler = new SyncSchedulerProperties(
                settings.timeframeDays(),
                settings.cron(),
                settings.cooldownMinutes(),
                new SyncSchedulerProperties.BackfillProperties(true, 2, 100, 60),
                settings.filters());
        targets = mock(SyncTargetProvider.class, delegatesTo(context.getBean(SyncTargetProvider.class)));
        backfill = new GitHubHistoricalBackfillService(
                targets,
                scheduler,
                properties,
                clients,
                context.getBean(GitHubIssuePages.class),
                pages,
                reviews,
                reviewComments,
                issueComments,
                pullRequests,
                repositories,
                SourceWritesFixture.over(transactions),
                Runnable::run,
                context.getBean(GitHubBackfillRepair.class));
    }

    /** Applies the service's own {@code @Transactional} methods, as its Spring proxy does. */
    private <T> T transactional(Class<T> type, T service) {
        TransactionManager manager = transactionManager;
        var factory = new ProxyFactory(service);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return type.cast(factory.getProxy());
    }

    @Test
    void shouldStoreClosingLinksBeyondTheEmbeddedFiftyReferences() {
        jdbc.update("""
                INSERT INTO github.issue(native_id,server_id,repository_id,number,title,state,comments_count,is_locked,created_at,updated_at)
                SELECT ? + n,?,?,n,'Closing target','OPEN',0,false,now(),now()
                FROM generate_series(101,151) AS numbers(n)
                """, base + 10000, serverId, repositoryId);
        stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                .thenAnswer(call -> {
                    askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return new GitHubContent.Data("""
                    {"node":{"closingIssuesReferences":{"nodes":[{"number":151,"repository":{"nameWithOwner":"%s"}}],
                    "pageInfo":{"hasNextPage":false}}}}
                    """.formatted(repositoryName), List.of());
                });

        SyncResult result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        long pullId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(pullRequests.findClosingIssuesById(
                        workspaceId,
                        null,
                        StoredWorkFixtures.selected(workspaceId, pullId).itemId()))
                .extracting(Issue::getNumber)
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(101, 151).boxed().toList());
        assertThat(askedInTransaction).containsExactly(false);
    }

    @Test
    void shouldRepeatOnlyTheClosingPageWhenItsFieldIsNullAfterATransientError() {
        var pulls = stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        var gap = new GitHubContent.Gap("node.closingIssuesReferences", GitHubContent.Failure.RETRYABLE);
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                .thenReturn(new GitHubContent.Data("""
                        {"node":{"closingIssuesReferences":null}}
                        """, List.of(gap)), new GitHubContent.Data("""
                        {"node":{"closingIssuesReferences":{"nodes":[],"pageInfo":{"hasNextPage":false}}}}
                        """, List.of()));

        var result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        verify(pulls).execute();
        verify(content, times(2)).read(any(), eq("GetPullRequestClosingIssues"), any(), any());
    }

    @Test
    void shouldCountOneUnavailableClosingPageAfterThreeTransportAttempts() {
        var pulls = stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        for (int attempt = 0; attempt < 3; attempt++) {
            gitHub.enqueue(new MockResponse.Builder().code(503).build());
        }
        readClosingPagesOverHttp();

        var result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        verify(pulls).execute();
        verify(content).read(any(), eq("GetPullRequestClosingIssues"), any(), any());
        assertThat(gitHub.getRequestCount()).isEqualTo(3);
        assertThat(metrics.counter("github.sync.errors.total", "category", "unavailable")
                        .count())
                .isOne();
        assertThat(metrics.counter("github.sync.errors.total", "category", "unknown")
                        .count())
                .isZero();
    }

    @Test
    void shouldLeaveQueuedCommentsUnreadWhenTheNextPullPageHitsALimitOnClosingLinks() {
        var first = pullRequestWithAConversationPage();
        first.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        first.getReviewThreads().setNodes(List.of());
        first.getReviewThreads().setTotalCount(0);
        first.getReviewThreads().setPageInfo(page(false, null));
        var second = pullRequestWithClosingReferences();
        second.setId("PR_second");
        second.setNumber(NUMBER + 1);
        second.setFullDatabaseId(BigInteger.valueOf(base + 1));
        var pulls = mock(RequestSpec.class);
        when(client.documentName("GetRepositoryPullRequests")).thenReturn(pulls);
        when(pulls.variable(anyString(), any())).thenReturn(pulls);
        var one = pullPage(first, true);
        var two = pullPage(second, false);
        when(pulls.execute()).thenReturn(Mono.just(one)).thenReturn(Mono.just(two));
        gitHub.enqueue(new MockResponse.Builder()
                .code(429)
                .addHeader("Retry-After", "3600")
                .build());
        readClosingPagesOverHttp();

        var result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result).isEqualTo(SyncResult.abortedRateLimit(1));
        verify(pulls, times(2)).execute();
        verify(content, never()).read(any(), eq("GetPullRequestComments"), any(), any());
        assertThat(gitHub.getRequestCount()).isOne();
        assertThat(metrics.counter("github.limits.received").count()).isOne();
        assertThat(metrics.counter("github.sync.errors.total", "category", "unknown")
                        .count())
                .isZero();
        var id = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole FROM github.pull_request p WHERE p.id = ?", Boolean.class, id))
                .isFalse();
    }

    private void readClosingPagesOverHttp() {
        var provider = GitHubCallsFixture.content(
                context.getBean(GitHubGraphQlConfig.class),
                applicationClient().forScope(workspaceId, Duration.ofSeconds(10)));
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                .thenAnswer(call -> provider.read(
                        call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3)));
    }

    @Test
    void shouldLeaveThePullRequestPageUnwrittenWhenClosingReferencesCannotBeCompleted() {
        stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                .thenReturn(new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));

        SyncResult result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(pullRequests.findByRepositoryIdAndNumber(repositoryId, NUMBER))
                .isEmpty();
    }

    private GHPullRequest pullRequestWithClosingReferences() {
        var pr = pullRequest();
        pr.getReviewThreads().setNodes(List.of());
        pr.getReviewThreads().setTotalCount(0);
        pr.getReviewThreads().setPageInfo(page(false, null));
        pr.setClosingIssuesReferences(closingReferences(101, 150, true));
        pr.setRepository(pr.getClosingIssuesReferences().getNodes().getFirst().getRepository());
        return pr;
    }

    private GHIssueConnection closingReferences(int from, int to, boolean more) {
        var repository = new GHRepository();
        repository.setNameWithOwner(repositoryName);
        var connection = new GHIssueConnection();
        connection.setNodes(IntStream.rangeClosed(from, to)
                .mapToObj(number -> {
                    var issue = new GHIssue();
                    issue.setNumber(number);
                    issue.setRepository(repository);
                    return issue;
                })
                .toList());
        connection.setPageInfo(page(more, "after-" + to));
        return connection;
    }

    private PullRequest openedPullRequest() {
        return openedPullRequest(NUMBER);
    }

    private PullRequest openedPullRequest(int number) {
        var repository = context.getBean(RepositoryRepository.class)
                .findByIdWithOrganization(repositoryId)
                .orElseThrow();
        var pull = new PullRequest();
        pull.setServerId(repository.getServerId());
        pull.setRepository(repository);
        pull.setNativeId(base + number - NUMBER);
        pull.setNumber(number);
        pull.setTitle("Work");
        pull.setHtmlUrl("https://example.com/repo/pull/" + number);
        pull.setState(GitHubWork.State.OPEN);
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setCommentsCount(0);
        pull.setCreatedAt(AT.toInstant());
        pull.setUpdatedAt(AT.toInstant());
        return pullRequests.saveAndFlush(pull);
    }

    private Issue openedIssue(@Nullable Integer commentsCount) {
        var repository = context.getBean(RepositoryRepository.class)
                .findByIdWithOrganization(repositoryId)
                .orElseThrow();
        var issue = new Issue();
        issue.setServerId(repository.getServerId());
        issue.setRepository(repository);
        issue.setNativeId(base);
        issue.setNumber(NUMBER);
        issue.setTitle("Work");
        issue.setState(GitHubWork.State.OPEN);
        issue.setCreatedAt(AT.toInstant());
        issue.setUpdatedAt(AT.toInstant());
        issue.setHtmlUrl("https://example.com/repo/issues/42");
        issue.setCommentsCount(commentsCount);
        return context.getBean(IssueRepository.class).saveAndFlush(issue);
    }

    private GitHubDiscussionReader discussionReader() {
        return new GitHubDiscussionReader(
                clients,
                context.getBean(GitHubSyncProperties.class),
                context.getBean(GitHubIssueCommentProcessor.class),
                context.getBean(GitHubPullRequestReviewProcessor.class),
                reviewComments,
                pullRequests,
                context.getBean(IssueRepository.class),
                SourceWritesFixture.over(
                        new TransactionTemplate(transactionManager),
                        () -> new ConnectionFencingToken(
                                integration().connectionId(), IntegrationKind.GITHUB, 0L, 0L)));
    }

    @Test
    void shouldRequireEveryDiscussionListWhenTheWebhookReportsNoComments() {
        var pull = openedPullRequest();
        long id = pull.getId();
        var target = GitHubTestEntities.target(pull);
        var reader = discussionReader();
        var empty = pageOf(List.of());
        var more = pageOf(List.of());
        more.put("totalCount", 1);
        more.put("pageInfo", Map.of("hasNextPage", true));
        var unfinishedThread = pageOf(List.of(thread(more)));
        var noCount = ScmDiscussionRead.providerError("unreadable reviewThreads.totalCount");
        for (var incomplete : List.of(
                Map.entry(
                        ScmDiscussionRead.providerError("unreadable reviews"),
                        Map.of("comments", empty, "reviewThreads", empty)),
                Map.entry(ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES), discussion(more, empty, empty)),
                Map.entry(ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES), discussion(empty, more, empty)),
                Map.entry(ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES), discussion(empty, empty, unfinishedThread)),
                Map.entry(ScmDiscussionRead.of(Outcome.COUNT_MISMATCH), discussion(empty, counted(1), empty)),
                Map.entry(noCount, discussion(empty, empty, counted(null))),
                Map.entry(noCount, discussion(empty, empty, counted(-1))),
                Map.entry(noCount, discussion(empty, empty, counted(0.5))))) {
            answerOverHttp("pullRequest", incomplete.getValue());
            assertThat(reader.read(workspaceId, integration().connectionId(), target))
                    .isEqualTo(incomplete.getKey());
            assertThat(jdbc.queryForObject(
                            "SELECT discussion_read_whole IS TRUE FROM github.pull_request p WHERE p.id = ?",
                            Boolean.class,
                            id))
                    .isFalse();
        }

        answerDiscussion("GetPullRequestDiscussion", "pullRequest", discussion(empty, empty, empty));

        assertThat(reader.read(workspaceId, integration().connectionId(), target)
                        .outcome())
                .isEqualTo(Outcome.WHOLE);
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM github.pull_request p WHERE p.id = ?",
                        Boolean.class,
                        id))
                .isTrue();
        assertThat(askedInTransaction).isNotEmpty().containsOnly(false);
    }

    @Test
    void shouldReadEveryPageOfEachListAndOfALongThread() throws InterruptedException {
        var pull = openedPullRequest();
        var later = thread(pageOf(List.of(inlineComment(6))));
        later.put("id", "thread_later_" + base);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(
                        continued(List.of(message(base + 1, "First page", person())), 2, "comments-1"),
                        pageOf(List.of(review("Ready to merge"))),
                        continued(
                                List.of(thread(continued(List.of(inlineComment(3)), 2, "replies-1"))),
                                2,
                                "threads-1")));
        answerThreadComments(pageOf(2, List.of(inlineComment(4))));
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                Map.of(
                        "comments", pageOf(2, List.of(message(base + 7, "Second page", person()))),
                        "reviewThreads", pageOf(2, List.of(later))));

        var read = discussionReader().read(workspaceId, integration().connectionId(), GitHubTestEntities.target(pull));

        assertThat(read.outcome()).isEqualTo(Outcome.WHOLE);
        assertThat(storedPull().getReviewsReadWholeAt()).isNotNull();
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.comment m WHERE m.server_id=? AND m.pull_request_id=? ORDER BY native_id",
                        String.class,
                        serverId,
                        pull.getId()))
                .containsExactly("First page", "Second page");
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.review_comment m WHERE m.server_id=? AND m.pull_request_id=? ORDER BY native_id",
                        String.class,
                        serverId,
                        pull.getId()))
                .containsExactly("Inline comment 3", "Inline comment 4", "Inline comment 6");
        assertThat(threads.findRecentIdsByPullRequestId(pull.getId(), Pageable.unpaged()))
                .hasSize(2);
        var asked = new ArrayList<JsonNode>();
        for (int i = 0; i < 3; i++)
            asked.add(JsonMapper.builder()
                    .build()
                    .readTree(Objects.requireNonNull(gitHub.takeRequest().getBody())
                            .utf8())
                    .path("variables"));
        assertThat(asked.get(1).path("threadId").asString()).isEqualTo("thread_" + base);
        assertThat(asked.get(1).path("after").asString()).isEqualTo("replies-1");
        assertThat(asked.get(2).path("commentsAfter").asString()).isEqualTo("comments-1");
        assertThat(asked.get(2).path("threadsAfter").asString()).isEqualTo("threads-1");
        assertThat(asked.get(2).path("withReviews").asBoolean(true)).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole FROM github.pull_request p WHERE p.id = ?",
                        Boolean.class,
                        pull.getId()))
                .isTrue();
    }

    /** A comment deleted between two pages moves the next one, so GitHub never lists it. The count still agrees. */
    @Test
    void shouldNotCertifyAListThatChangedBetweenItsPages() {
        var pull = openedPullRequest();
        var none = pageOf(List.of());
        var first = message(base + 1, "First page", person());
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(continued(List.of(first), 2, "comments-1"), none, none));
        answerDiscussion("GetPullRequestDiscussion", "pullRequest", Map.of("comments", pageOf(2, List.of(first))));

        assertThat(discussionReader()
                        .read(workspaceId, integration().connectionId(), GitHubTestEntities.target(pull))
                        .outcome())
                .isEqualTo(Outcome.COUNT_MISMATCH);
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM github.pull_request p WHERE p.id = ?",
                        Boolean.class,
                        pull.getId()))
                .isFalse();
    }

    /** A webhook or a sync stored the first comment of the thread before, which says nothing against the read. */
    @Test
    void shouldReadTheDiscussionWholeWhenTheMirrorHoldsAnInlineCommentAlready() {
        var pull = openedPullRequest();
        var target = GitHubTestEntities.target(pull);
        var none = pageOf(List.of());
        var root = inlineComment(3);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(none, none, pageOf(List.of(thread(pageOf(List.of(root)))))));
        assertThat(discussionReader()
                        .read(workspaceId, integration().connectionId(), target)
                        .outcome())
                .isEqualTo(Outcome.WHOLE);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(none, none, pageOf(List.of(thread(pageOf(List.of(root, inlineComment(4))))))));

        assertThat(discussionReader()
                        .read(workspaceId, integration().connectionId(), target)
                        .outcome())
                .isEqualTo(Outcome.WHOLE);

        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.review_comment m WHERE m.server_id=? AND m.pull_request_id=? ORDER BY native_id",
                        String.class,
                        serverId,
                        pull.getId()))
                .containsExactly("Inline comment 3", "Inline comment 4");
    }

    /** After GitHub deletes the first comment, it lists the thread under the next one, which the mirror holds already. */
    @Test
    void shouldKeepTheRootOfTheStoredThreadWhenGitHubListsItWithoutItsFirstComment() {
        var pull = openedPullRequest();
        var target = GitHubTestEntities.target(pull);
        var none = pageOf(List.of());
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(none, none, pageOf(List.of(thread(pageOf(List.of(inlineComment(3), inlineComment(4))))))));
        assertThat(discussionReader()
                        .read(workspaceId, integration().connectionId(), target)
                        .outcome())
                .isEqualTo(Outcome.WHOLE);
        // An earlier release made the second comment the root when a webhook had stored the first one.
        assertThat(jdbc.update("""
                UPDATE github.review_thread t SET root_comment_id = c.id FROM github.review_comment c
                WHERE c.thread_id = t.id AND t.native_id = ? AND c.native_id = ?
                AND EXISTS (SELECT 1 FROM github.connected_repository m
                    WHERE m.workspace_id=? AND m.server_id=t.server_id AND m.native_id=?)
                """, base + 3, base + 4, workspaceId, base)).isOne();
        assertThat(jdbc.update(
                        "DELETE FROM github.review_comment c USING github.connected_repository m WHERE c.native_id = ? AND c.pull_request_id=? AND m.workspace_id=? AND m.server_id=c.server_id AND m.native_id=?",
                        base + 3,
                        pull.getId(),
                        workspaceId,
                        base))
                .isOne();
        var second = inlineComment(4);
        second.put("replyTo", null);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(none, none, pageOf(List.of(thread(pageOf(List.of(second)))))));

        assertThat(discussionReader()
                        .read(workspaceId, integration().connectionId(), target)
                        .outcome())
                .isEqualTo(Outcome.WHOLE);

        assertThat(jdbc.queryForList("""
                SELECT t.native_id FROM github.review_thread t
                JOIN github.review_comment c ON c.id = t.root_comment_id WHERE t.server_id=? AND t.pull_request_id = ?
                """, Long.class, serverId, pull.getId())).containsExactly(base + 3);
    }

    /** What GitHub sends for a comment. It writes a BigInt as text, and null for the author of a deleted account. */
    private static Map<String, @Nullable Object> message(
            long id, String body, @Nullable Map<String, @Nullable Object> author) {
        var message = new HashMap<String, @Nullable Object>();
        message.put("id", "node_" + id);
        message.put("fullDatabaseId", String.valueOf(id));
        message.put("body", body);
        message.put("url", "https://example.com/repo/discussion/" + id);
        message.put("createdAt", AT.toString());
        message.put("updatedAt", AT.toString());
        message.put("author", author);
        return message;
    }

    private static Map<String, @Nullable Object> person() {
        var person = new HashMap<String, @Nullable Object>(bot());
        person.put("__typename", "User");
        person.put("login", "example-person-" + base);
        person.put("id", "U_" + base);
        person.put("databaseId", base + 501);
        person.put("name", null);
        person.put("email", "");
        person.put("createdAt", AT.toString());
        person.put("updatedAt", AT.toString());
        return person;
    }

    private static Map<String, @Nullable Object> bot() {
        var bot = new HashMap<String, @Nullable Object>();
        bot.put("__typename", "Bot");
        bot.put("login", "example-bot-" + base);
        bot.put("id", "BOT_" + base);
        bot.put("databaseId", base + 502);
        bot.put("avatarUrl", "https://example.com/avatar.png");
        return bot;
    }

    private static Map<String, @Nullable Object> review(String body) {
        var review = message(base + 2, body, person());
        review.put("state", "APPROVED");
        review.put("submittedAt", AT.toString());
        review.put("commit", Map.of("oid", "a".repeat(40)));
        return review;
    }

    /** The third comment opens the thread, and each later one answers it. */
    private static Map<String, @Nullable Object> inlineComment(int index) {
        var comment = message(base + index, "Inline comment " + index, index == 3 ? bot() : null);
        comment.put("path", "src/App.java");
        comment.put("line", 1);
        comment.put("originalLine", 1);
        comment.put("startLine", null);
        comment.put("originalStartLine", null);
        comment.put("diffHunk", "@@ -1 +1 @@");
        comment.put("outdated", false);
        comment.put("state", "SUBMITTED");
        comment.put(
                "replyTo",
                index == 3 ? null : Map.of("id", "node_" + (base + 3), "fullDatabaseId", String.valueOf(base + 3)));
        comment.put("commit", Map.of("oid", "a".repeat(40)));
        comment.put("originalCommit", Map.of("oid", "a".repeat(40)));
        comment.put(
                "pullRequestReview", Map.of("id", "node_" + (base + 2), "fullDatabaseId", String.valueOf(base + 2)));
        return comment;
    }

    private static Map<String, @Nullable Object> thread(Map<String, @Nullable Object> comments) {
        var thread = new HashMap<String, @Nullable Object>();
        thread.put("id", "thread_" + base);
        thread.put("path", "src/App.java");
        thread.put("line", 1);
        thread.put("startLine", 1);
        thread.put("originalLine", 1);
        thread.put("originalStartLine", null);
        thread.put("diffSide", "RIGHT");
        thread.put("startDiffSide", null);
        thread.put("isResolved", false);
        thread.put("isOutdated", false);
        thread.put("resolvedBy", null);
        thread.put("comments", comments);
        return thread;
    }

    private static Map<String, @Nullable Object> pageOf(List<?> nodes) {
        return pageOf(nodes.size(), nodes);
    }

    /** The last page of a list with this many entries. */
    private static Map<String, @Nullable Object> pageOf(int total, List<?> nodes) {
        return new HashMap<>(Map.of("nodes", nodes, "totalCount", total, "pageInfo", Map.of("hasNextPage", false)));
    }

    /** A page of a list with this many entries, before the page that this cursor opens. */
    private static Map<String, @Nullable Object> continued(List<?> nodes, int total, String cursor) {
        var page = pageOf(total, nodes);
        page.put("pageInfo", Map.of("hasNextPage", true, "endCursor", cursor));
        return page;
    }

    /** A last page without a comment, under this count. */
    private static Map<String, @Nullable Object> counted(@Nullable Number total) {
        var page = pageOf(List.of());
        page.put("totalCount", total);
        return page;
    }

    private static Map<String, Map<String, @Nullable Object>> discussion(
            Map<String, @Nullable Object> comments,
            Map<String, @Nullable Object> reviews,
            Map<String, @Nullable Object> threads) {
        return Map.of("comments", comments, "reviews", reviews, "reviewThreads", threads);
    }

    private void answerDiscussion(String document, String field, Map<String, ?> result) {
        assertVendorCouldReturn(GITHUB, document, "repository." + field, result);
        answerOverHttp(field, result);
    }

    /**
     * GitHub answers the next read with this discussion. The read goes through the client of the application, because
     * its mapper decides which Java types the reader sees. Only the address of GitHub differs.
     */
    private void answerOverHttp(String field, Map<String, ?> result) {
        respond("repository", Map.of(field, result));
    }

    private void answerThreadComments(Map<String, @Nullable Object> page) {
        var thread = Map.of("comments", page);
        assertVendorCouldReturn(GITHUB, "GetThreadComments", "node", thread);
        respond("node", thread);
    }

    private void respond(String root, Map<String, ?> result) {
        var body = JsonMapper.builder()
                .build()
                .writeValueAsString(Map.of(
                        "data",
                        Map.of(
                                "rateLimit",
                                Map.of("cost", 1, "limit", 5000, "remaining", 4999, "resetAt", "2025-01-03T11:00:00Z"),
                                root,
                                result)));
        gitHub.enqueue(new MockResponse.Builder()
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build());
        var application = applicationClient();
        doAnswer(call -> {
                    askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return application.forScope(workspaceId, call.<Duration>getArgument(2));
                })
                .when(clients)
                .forConnection(eq(workspaceId), any(), any());
    }

    private GitHubGraphQlClientProvider applicationClient() {
        var address = URI.create("http://127.0.0.1:" + gitHub.getPort() + "/graphql");
        ExchangeFilterFunction http = (request, next) ->
                next.exchange(ClientRequest.from(request).url(address).build());
        return new GitHubGraphQlClientProvider(GitHubCallsFixture.over(
                http,
                "synthetic-token",
                context.getBean(GitHubGraphQlConfig.class),
                metrics,
                Clock.systemUTC(),
                integration().connectionId()));
    }

    @ParameterizedTest
    @CsvSource({
        "complete, WHOLE, 1, 1, 3",
        "short, COUNT_MISMATCH, 0, 0, 0",
        "reply, NOTE_NOT_STORED, 1, 1, 2",
        "review, NOTE_NOT_STORED, 1, 0, 0",
        "comment, NOTE_NOT_STORED, 0, 0, 0",
        "empty_thread, NOTE_NOT_STORED, 1, 1, 0"
    })
    void shouldRequireTheWholeThreadBeforeCertifyingAllThreeDiscussionSources(
            String scenario, Outcome expected, int storedComments, int storedReviews, int storedInline) {
        boolean complete = expected == Outcome.WHOLE;
        var pull = openedPullRequest();
        long id = pull.getId();
        var review = review("Ready to merge");
        var comments = IntStream.rangeClosed(3, 5)
                .mapToObj(PartialDiscussionMirrorIntegrationTest::inlineComment)
                .toList();
        var message = message(base + 1, "Run both examples", person());
        var replies = pageOf(scenario.equals("empty_thread") ? List.of() : comments);
        if (scenario.equals("short")) replies.put("totalCount", comments.size() + 1);
        if (scenario.equals("reply")) comments.getLast().put("fullDatabaseId", null);
        if (scenario.equals("review")) review.put("fullDatabaseId", null);
        if (scenario.equals("comment")) message.put("fullDatabaseId", null);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                discussion(pageOf(List.of(message)), pageOf(List.of(review)), pageOf(List.of(thread(replies)))));

        var outcome = discussionReader()
                .read(workspaceId, integration().connectionId(), GitHubTestEntities.target(pull))
                .outcome();

        assertThat(outcome).isEqualTo(expected);
        var storedPull = pullRequests.findById(id).orElseThrow();
        if (expected == Outcome.NOTE_NOT_STORED)
            assertThat(storedPull.getDiscussionReadWhole()).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM github.pull_request p WHERE p.id = ?",
                        Boolean.class,
                        id))
                .isEqualTo(complete);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.comment m WHERE m.server_id=? AND m.pull_request_id=?",
                        String.class,
                        serverId,
                        id))
                .containsExactlyElementsOf(storedComments == 1 ? List.of("Run both examples") : List.of());
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.review m WHERE m.server_id=? AND m.pull_request_id=?",
                        String.class,
                        serverId,
                        id))
                .containsExactlyElementsOf(storedReviews == 1 ? List.of("Ready to merge") : List.of());
        assertThat(threads.findRecentIdsByPullRequestId(id, Pageable.unpaged())).hasSize(storedInline > 0 ? 1 : 0);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.review_comment m WHERE m.server_id=? AND m.pull_request_id=? ORDER BY native_id",
                        String.class,
                        serverId,
                        id))
                .containsExactlyElementsOf(List.of("Inline comment 3", "Inline comment 4", "Inline comment 5")
                        .subList(0, storedInline));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.review_comment m WHERE m.server_id=? AND m.pull_request_id=?"
                                + " AND in_reply_to_id IS NOT NULL",
                        Long.class,
                        serverId,
                        id))
                .isEqualTo(Math.max(0L, storedInline - 1L));
    }

    @ParameterizedTest
    @CsvSource({
        "WHOLE, false, 1",
        "WHOLE, true, 1",
        "WHOLE, false, 0",
        "PARTIAL_MORE_PAGES, false, 1",
        "COUNT_MISMATCH, false, 1",
        "NOTE_NOT_STORED, false, 1"
    })
    void shouldSupplyTheGitHubIssueCountOnlyAfterTheLastCommentPage(Outcome expected, boolean known, int listed) {
        boolean complete = expected == Outcome.WHOLE;
        var issues = context.getBean(IssueRepository.class);
        var saved = openedIssue(known ? 1 : null);
        long id = saved.getId();
        var comment = message(base + 1, "Run both examples", person());
        if (expected == Outcome.NOTE_NOT_STORED) comment.put("fullDatabaseId", null);
        var page = pageOf(listed == 0 ? List.of() : List.of(comment));
        boolean more = expected == Outcome.PARTIAL_MORE_PAGES;
        var pageInfo = new HashMap<String, @Nullable Object>(Map.of("hasNextPage", more));
        pageInfo.put("endCursor", listed == 0 ? null : "cursor");
        page.put("pageInfo", pageInfo);
        if (more || expected == Outcome.COUNT_MISMATCH) page.put("totalCount", 2);
        answerDiscussion("GetIssueComments", "issue", Map.of("comments", page));
        // The second answer names the same next page again, so no answer can be the last one.
        if (more) {
            var repeated = new HashMap<String, @Nullable Object>(page);
            repeated.put("nodes", List.of(message(base + 2, "Run them again", person())));
            answerDiscussion("GetIssueComments", "issue", Map.of("comments", repeated));
        }

        var outcome = discussionReader()
                .read(workspaceId, integration().connectionId(), GitHubTestEntities.target(saved))
                .outcome();

        assertThat(outcome).isEqualTo(expected);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.comment m WHERE m.server_id=? AND m.issue_id=?",
                        String.class,
                        serverId,
                        id))
                .containsExactlyElementsOf(complete && listed == 1 ? List.of("Run both examples") : List.of());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var stored = issues.findByIdWithRepository(id).orElseThrow();
            if (!complete) assertThat(stored.getCommentsCount()).isNull();
            else assertThat(stored.getCommentsCount()).isEqualTo(listed);
        });
    }

    /** A sync page locks the work and then stores its comments, in one transaction. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreTheDiscussionWhileASyncStoresTheSameComment(boolean pullRequest) throws Exception {
        var work = pullRequest ? openedPullRequest() : openedIssue(null);
        long id = work.getId();
        var comments = pageOf(List.of(message(base + 1, "Run both examples", person())));
        var none = pageOf(List.of());
        if (pullRequest) answerDiscussion("GetPullRequestDiscussion", "pullRequest", discussion(comments, none, none));
        else answerDiscussion("GetIssueComments", "issue", Map.of("comments", comments));
        var synced = new GitHubCommentDTO(
                base + 1,
                "node_" + (base + 1),
                "https://example.com/repo/discussion/" + (base + 1),
                "Run both examples",
                null,
                AT.toInstant(),
                AT.toInstant());

        var sync = HeldTransaction.holdIn(
                new TransactionTemplate(transactionManager),
                jdbc,
                () -> {
                    if (pullRequest) pullRequests.lockById(id);
                    else
                        jdbc.queryForList(
                                "SELECT id FROM github.issue i WHERE i.id = ? FOR NO KEY UPDATE", Long.class, id);
                },
                () -> context.getBean(GitHubIssueCommentProcessor.class)
                        .process(
                                synced,
                                NUMBER,
                                ProcessingContext.forSync(
                                        workspaceId, work.getRepository(), IdentityProviderType.GITHUB),
                                CommentRead.UNCONFIRMED));
        var reading = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() ->
                discussionReader().read(workspaceId, integration().connectionId(), GitHubTestEntities.target(work))));
        sync.commitAfter(
                reading,
                () -> assertThat(reading).as("the reader waits for the work").isNotDone());

        assertThat(reading.get(20, TimeUnit.SECONDS).outcome()).isEqualTo(Outcome.WHOLE);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.comment m WHERE m.server_id=? AND m."
                                + (pullRequest ? "pull_request_id" : "issue_id") + "=?",
                        String.class,
                        serverId,
                        id))
                .containsExactly("Run both examples");
    }

    /** A provider with six threads: the first page holds five resolved ones. The sixth, still open, never arrives. */
    @Test
    void shouldReportTheStopAndAPartialCaptureWhenARateLimitEndsTheThreadPager() {
        stubPullRequestPage();
        stubThreadPagerHittingACriticalRateLimit();

        SyncResult result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .hasSize(5);
        assertThat(result.status())
                .as("a sync that a rate limit cut short says so, and its timestamp stays for a retry")
                .isEqualTo(SyncResult.Status.ABORTED_RATE_LIMIT);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldSettleOnlyTheFinishedDiscussionWhenBackfillLosesTheInstallation(boolean reviews) {
        var first = pullRequest();
        var second = pullRequest();
        second.setId("PR_second");
        second.setNumber(NUMBER + 1);
        second.setFullDatabaseId(BigInteger.valueOf(base + 1));
        for (var pull : List.of(first, second)) {
            pull.getReviewThreads().setNodes(List.of());
            pull.getReviewThreads().setPageInfo(page(false, null));
            pull.getReviewThreads().setTotalCount(0);
            if (reviews) {
                pull.getReviews().setTotalCount(1);
                pull.getReviews().setPageInfo(page(true, "review"));
            } else {
                pull.getComments().setTotalCount(1);
                pull.getComments().setPageInfo(page(true, "comment"));
            }
        }
        stubPage("GetRepositoryPullRequestsHistorical", first, second);
        stubNoIssues();
        if (reviews) {
            var empty = new GHPullRequestReviewConnection();
            empty.setNodes(List.of());
            empty.setPageInfo(page(false, null));
            answers(
                    "GetPullRequestReviews",
                    answer("repository.pullRequest.reviews", empty),
                    new GitHubContent.Failed(new GitHubContent.Refused(17L)));
        } else {
            stubTheConversation(
                    conversationPage(base + 200, false), new GitHubContent.Failed(new GitHubContent.Refused(17L)));
        }
        assertThatThrownBy(this::runBackfill)
                .isInstanceOfSatisfying(
                        InstallationRefusedException.class,
                        failure -> assertThat(failure.getInstallationId()).isEqualTo(17L));
        verifyRequests(reviews ? "GetPullRequestReviews" : "GetPullRequestComments", 2);
        assertThat(jdbc.queryForList(
                        "SELECT discussion_read_whole FROM github.pull_request m WHERE m.server_id=? AND m.repository_id = ? ORDER BY number",
                        Boolean.class,
                        serverId,
                        repositoryId))
                .containsExactly(true, false);
    }

    @Test
    void shouldContinueToDiscussionsAfterAnEmptyFinalHistoryPage() {
        seedCompletedHistory();
        var monitor = monitors.findById(monitorId).orElseThrow();
        monitor.setPullRequestBackfillCheckpoint(NUMBER);
        monitor.setPullRequestSyncCursor("after-last-pull");
        monitors.saveAndFlush(monitor);
        stubNoIssues();
        stubPage("GetRepositoryPullRequestsHistorical");

        runStoredBatch();

        assertThat(storedTarget().isBackfillComplete()).isFalse();
        critical.set(true);
        assertThat(backfill.runBackfillBatch(storedTarget(), 1, BackfillPageObserver.NOOP))
                .isFalse();
        critical.set(false);
        answers("GetPullRequestReviews", reviewPage());
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));

        runStoredBatch();

        assertRepaired();
        verify(client).documentName("GetRepositoryPullRequestsHistorical");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordAWholeReviewListWhileTheThreadListIsStillPartial(boolean moreReviews) {
        var pull = pullRequest();
        if (moreReviews) {
            pull.getReviews().setTotalCount(1);
            pull.getReviews().setPageInfo(page(true, "review"));
            answers("GetPullRequestReviews", reviewPage());
        }
        stubPage("GetRepositoryPullRequestsHistorical", pull);
        stubNoIssues();
        answers("GetPullRequestReviewComments", new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));

        runStoredBatch();

        var stored = storedPull();
        assertThat(stored.getDiscussionReadWhole()).isFalse();
        assertThat(stored.getReviewsReadWholeAt()).isNotNull();
        pullRequests.recordReviewsRead(stored.getId(), Instant.EPOCH);
        assertThat(storedPull().getReviewsReadWholeAt()).isEqualTo(stored.getReviewsReadWholeAt());
    }

    @Test
    void shouldFinishHistoryOnlyAfterTheNextBatchStoresTheMissingReview() {
        var pull = pullRequest();
        pull.getReviewThreads().setNodes(List.of());
        pull.getReviewThreads().setTotalCount(0);
        pull.getReviewThreads().setPageInfo(page(false, null));
        pull.getReviews().setTotalCount(1);
        pull.getReviews().setPageInfo(page(true, "review"));
        stubPage("GetRepositoryPullRequestsHistorical", pull);
        stubNoIssues();
        answers("GetPullRequestReviews", new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE), reviewPage());

        runStoredBatch();

        assertThat(storedTarget().isBackfillComplete()).isFalse();
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
        assertThat(storedPull().getReviewsReadWholeAt()).isNull();
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));
        runStoredBatch();

        assertRepaired();
        assertThat(storedPull().getReviewsReadWholeAt()).isNotNull();
        verify(client, times(1)).documentName("GetRepositoryPullRequestsHistorical");
    }

    @ParameterizedTest
    @EnumSource(names = {"NOT_FOUND", "FORBIDDEN"})
    void shouldLeaveAnUnavailablePullRequestPartialWithoutBlockingHistory(GitHubContent.Failure refusal) {
        seedCompletedHistory();
        answers("GetPullRequestReviews", new GitHubContent.Failed(refusal, "repository.pullRequest"));

        runScheduledBatch();

        verifyRequests("GetPullRequestReviews", 1);
        assertThat(storedTarget().isBackfillComplete()).isTrue();
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
    }

    @Test
    void shouldReadPartialDiscussionsOnTheScheduledCheckOfCompletedHistory() {
        seedCompletedHistory();
        answers("GetPullRequestReviews", reviewPage());
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));

        runScheduledBatch();

        assertRepaired();
        verify(comments).process(any(), eq(NUMBER), any(), eq(CommentRead.UNCONFIRMED));
    }

    @Test
    void shouldNotReadTheDiscussionAgainWhenGitHubDoesNotListTheReviewOfAComment() {
        seedCompletedHistory();
        var none = new GHPullRequestReviewConnection();
        none.setNodes(List.of());
        none.setTotalCount(0);
        none.setPageInfo(page(false, null));
        answers("GetPullRequestReviews", answer("repository.pullRequest.reviews", none));
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));

        runScheduledBatch();

        assertThat(storedPull().getDiscussionReadWhole()).isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT review_id FROM github.review_comment m WHERE m.server_id=? AND m.pull_request_id = ?",
                        Long.class,
                        serverId,
                        storedPull().getId()))
                .hasSize(1)
                .containsOnlyNulls();
        var monitor = monitors.findById(monitorId).orElseThrow();
        monitor.setBackfillLastRunAt(AT.toInstant());
        monitors.saveAndFlush(monitor);
        runScheduledBatch(0);
        verifyRequests("GetPullRequestReviews", 1);
    }

    @Test
    void shouldLeaveANewerRequestForAnotherPassWhenTheLastPageArrives() {
        seedCompletedHistory();
        long id = storedPull().getId();
        var response = reviewPage();
        answers("GetPullRequestReviews", response);
        stubTheSixthThread();
        var last = conversationPage(base + 200, false);
        when(content.read(any(), eq("GetPullRequestComments"), any(), any()))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    // A webhook asks for another read after sync read the review threads.
                    pullRequests.recordDiscussionRead(id, false);
                    return last;
                })
                .thenReturn(last);

        runScheduledBatch();

        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
        // The scheduler waits a day before it inspects a completed history again.
        var monitor = monitors.findById(monitorId).orElseThrow();
        monitor.setBackfillLastRunAt(AT.toInstant());
        monitors.saveAndFlush(monitor);
        runScheduledBatch();
        assertRepaired();
    }

    @Test
    void shouldKeepANewerRequestWhenAnEmbeddedPageOrItsFollowUpFinishes() {
        long id = openedPullRequest().getId();
        var seen = pullRequests.startDiscussionPages(id).orElseThrow();
        pullRequests.recordDiscussionRead(id, false);
        assertThat(pullRequests.completeDiscussionRead(id, seen)).isZero();
        pullRequests.recordDiscussionRead(id, true);
        assertThat(pullRequests.startDiscussionPages(id)).isEmpty();
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
    }

    @Test
    void shouldAdvancePastAWarningAndReadTheLowerNumberInTheNextBatch() {
        seedCompletedHistory();
        var higher = openedPullRequest(NUMBER + 1);
        pullRequests.recordDiscussionRead(higher.getId(), false);
        var response = reviewPage();
        when(content.read(any(), eq("GetPullRequestReviews"), any(), any())).thenAnswer(call -> {
            GitHubContent.Arguments args = call.getArgument(2);
            return Objects.equals(args.numbers().get("number"), NUMBER + 1)
                    ? new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE)
                    : response;
        });
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));

        runScheduledBatch();

        assertThat(storedTarget().pullRequestBackfillCheckpoint()).isEqualTo(NUMBER);
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
        runStoredBatch();

        assertRepaired();
        assertThat(pullRequests.findById(higher.getId()).orElseThrow().getDiscussionReadWhole())
                .isFalse();
        verifyRequests("GetPullRequestReviews", 2);
    }

    @Test
    void shouldReserveTheRemainingBudgetForNormalSyncAndResumeTheRepairLater() {
        seedCompletedHistory();
        when(clients.getRateLimitRemaining(workspaceId)).thenReturn(1);
        runScheduledBatch(0);
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
        when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        answers("GetPullRequestReviews", reviewPage());
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));
        runScheduledBatch();
        assertRepaired();
        runScheduledBatch(0);
        assertThat(storedPull().getDiscussionReadWhole()).isTrue();
    }

    @Test
    void shouldKeepTheCheckpointWhenTheDiscussionHitsARateLimit() {
        seedCompletedHistory();
        answers("GetPullRequestReviews", reviewPage());
        stubThreadPagerHittingACriticalRateLimit();

        runScheduledBatch(0);

        assertThat(critical.get()).isTrue();
        assertThat(storedTarget().pullRequestBackfillCheckpoint()).isEqualTo(NUMBER);
        assertThat(storedTarget().isBackfillComplete()).isFalse();
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
    }

    @Test
    void shouldKeepTheCheckpointWhenGitHubThrottlesReviewCommentsWithPointsLeft() {
        checkNestedThrottle("GetReviewComments");
    }

    @Test
    void shouldKeepTheCheckpointWhenGitHubThrottlesThreadCommentsWithPointsLeft() {
        checkNestedThrottle("GetThreadComments");
    }

    private void checkNestedThrottle(String document) {
        seedCompletedHistory();
        var nested = thread(6, false);
        nested.getComments().setTotalCount(2);
        nested.getComments().setPageInfo(page(true, "after-first-comment"));
        boolean review = document.equals("GetReviewComments");
        answers("GetPullRequestReviews", reviewPage(review ? nested.getComments() : null));
        if (!review) {
            var threadsPage = new GHPullRequestReviewThreadConnection();
            threadsPage.setNodes(List.of(nested));
            threadsPage.setTotalCount(1);
            threadsPage.setPageInfo(page(false, null));
            answers("GetPullRequestReviewComments", answer("repository.pullRequest.reviewThreads", threadsPage));
        }
        answers(document, limited());

        runScheduledBatch(0);

        verifyRequests(document, 1);
        assertThat(critical.get()).isFalse();
        assertThat(storedTarget().pullRequestBackfillCheckpoint()).isEqualTo(NUMBER);
        assertThat(storedTarget().isBackfillComplete()).isFalse();
        assertThat(storedPull().getDiscussionReadWhole()).isFalse();
    }

    private void seedCompletedHistory() {
        pullRequests.recordDiscussionRead(openedPullRequest().getId(), false);
        var monitor = monitors.findById(monitorId).orElseThrow();
        monitor.setIssueBackfillHighWaterMark(0);
        monitor.setIssueBackfillCheckpoint(0);
        monitor.setPullRequestBackfillHighWaterMark(1);
        monitor.setPullRequestBackfillCheckpoint(0);
        monitor.setIssuesSyncedAt(AT.toInstant());
        monitor.setPullRequestsSyncedAt(AT.toInstant());
        monitor.setBackfillLastRunAt(AT.toInstant());
        monitors.saveAndFlush(monitor);
    }

    private void runScheduledBatch() {
        runScheduledBatch(1);
    }

    private void runScheduledBatch(int processed) {
        var target = storedTarget();
        var session = new SyncTargetProvider.SyncSession(
                workspaceId,
                "history",
                "History",
                "partial",
                null,
                null,
                List.of(target),
                new SyncContextProvider.SyncContext(workspaceId, "history", "History", null),
                integration().connectionId());
        doReturn(List.of(session)).when(targets).getSyncSessions(IntegrationKind.GITHUB);
        assertThat(backfill.runBackfillCycle().repositoriesProcessed()).isEqualTo(processed);
    }

    private SyncTarget storedTarget() {
        return context.getBean(SyncTargetProvider.class)
                .getSyncTargetsForScope(workspaceId, IntegrationKind.GITHUB)
                .getFirst();
    }

    private void runStoredBatch() {
        assertThat(backfill.runBackfillBatch(storedTarget(), 1, BackfillPageObserver.NOOP))
                .isTrue();
    }

    private PullRequest storedPull() {
        return pullRequests.findByRepositoryIdAndNumber(repositoryId, NUMBER).orElseThrow();
    }

    /** GitHub answers these to the reads of a document, in order, and then repeats the last. */
    private void answers(String document, GitHubContent.Answer first, GitHubContent.Answer... next) {
        when(content.read(any(), eq(document), any(), any())).thenReturn(first, next);
    }

    private void verifyRequests(String document, int count) {
        verify(content, times(count)).read(any(), eq(document), any(), any());
    }

    private static GitHubContent.Failed limited() {
        return new GitHubContent.Failed(new GitHubContent.Wait(Instant.now().plusSeconds(3600)));
    }

    private GitHubContent.Data reviewPage() {
        return reviewPage(null);
    }

    private GitHubContent.Data reviewPage(@Nullable GHPullRequestReviewCommentConnection comments) {
        var review = new GHPullRequestReview();
        review.setId("R_" + base);
        review.setFullDatabaseId(BigInteger.valueOf(base + 500));
        review.setState(GHPullRequestReviewState.APPROVED);
        review.setSubmittedAt(AT);
        review.setCreatedAt(AT);
        review.setUpdatedAt(AT);
        review.setBody("Approved");
        if (comments != null) review.setComments(comments);
        var page = new GHPullRequestReviewConnection();
        page.setNodes(List.of(review));
        page.setTotalCount(1);
        page.setPageInfo(page(false, null));
        return answer("repository.pullRequest.reviews", page);
    }

    private void assertRepaired() {
        var pull = storedPull();
        assertThat(jdbc.queryForList(
                        "SELECT body FROM github.review m WHERE m.server_id=? AND m.pull_request_id=?",
                        String.class,
                        serverId,
                        pull.getId()))
                .containsExactly("Approved");
        assertThat(threads.findRecentIdsByPullRequestId(pull.getId(), Pageable.unpaged()))
                .hasSize(1);
        assertThat(issueComments(base + 200)).isOne();
        assertThat(pull.getDiscussionReadWhole()).isTrue();
        assertThat(storedTarget().isBackfillComplete()).isTrue();
    }

    private void stubNoIssues() {
        var noIssues = new GHIssueConnection();
        noIssues.setNodes(List.of());
        noIssues.setTotalCount(0);
        noIssues.setPageInfo(page(false, null));
        var issueSpec = mock(RequestSpec.class);
        when(client.documentName("GetRepositoryIssuesHistorical")).thenReturn(issueSpec);
        when(issueSpec.variable(anyString(), any())).thenReturn(issueSpec);
        var issues = valid("repository.issues", GHIssueConnection.class, noIssues);
        when(issueSpec.execute()).thenReturn(Mono.just(issues));
    }

    private void runBackfill() {
        backfill.runBackfillBatch(
                SyncTargetTestBuilder.syncTarget()
                        .id(monitorId)
                        .nativeId(base)
                        .scopeId(workspaceId)
                        .repositoryNameWithOwner(repositoryName)
                        .issueBackfillHighWaterMark(0)
                        .issueBackfillCheckpoint(0)
                        .build(),
                10,
                BackfillPageObserver.NOOP);
    }

    /** A backfill reads the lists past their first page too, instead of leaving them to a sync that may never come. */
    @Test
    void shouldReadEveryThreadAndCaptureThemWholeWhenABackfilledListHasMorePages() {
        stubPage("GetRepositoryPullRequestsHistorical", pullRequestWithAThreadCommentPage());
        stubTheRestOfTheFirstThread();
        stubNoIssues();
        stubTheSixthThread();

        runBackfill();

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .hasSize(6);
        assertTheRestWasAskedForOutsideTransactionsAndStored();
    }

    /** A sync reads the rest of a thread list and of a thread's comments with no transaction open, then stores both. */
    @Test
    void shouldAskGitHubWithNoTransactionOpenWhenAThreadListAndItsCommentsHaveMorePages() {
        stubPage("GetRepositoryPullRequests", pullRequestWithAThreadCommentPage());
        stubTheRestOfTheFirstThread();
        stubTheSixthThread();

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .hasSize(6);
        assertTheRestWasAskedForOutsideTransactionsAndStored();
    }

    @ParameterizedTest
    @EnumSource(names = {"NOT_FOUND", "FORBIDDEN"})
    void shouldStoreTheFirstThreadPageWhenGitHubRefusesTheNextDuringRepair(GitHubContent.Failure refusal) {
        seedCompletedHistory();
        answers("GetPullRequestReviews", reviewPage());
        answers(
                "GetPullRequestReviewComments",
                threadPageWithMore(),
                new GitHubContent.Failed(refusal, "repository.pullRequest"));

        runScheduledBatch();

        verifyRequests("GetPullRequestReviewComments", 2);
        var pull = storedPull();
        assertThat(threads.findRecentIdsByPullRequestId(pull.getId(), Pageable.unpaged()))
                .hasSize(1);
        assertThat(pull.getDiscussionReadWhole()).isFalse();
    }

    private static GitHubContent.Data threadPageWithMore() {
        var sixth = new GHPullRequestReviewThreadConnection();
        sixth.setNodes(List.of(thread(6, false)));
        sixth.setTotalCount(7);
        sixth.setPageInfo(page(true, "after-six"));
        return answer("repository.pullRequest.reviewThreads", sixth);
    }

    /** A thread page that fails after another was read leaves the threads already read stored, and says it stopped. */
    @Test
    void shouldStoreTheThreadsAlreadyReadWhenALaterThreadPageFails() {
        stubPullRequestPage();
        answers(
                "GetPullRequestReviewComments",
                threadPageWithMore(),
                new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .as("the five embedded threads and the sixth from the page that arrived")
                .hasSize(6);
    }

    /** A database error in the write reaches the caller, whose retry decides what a deadlock or a lost row means. */
    @Test
    void shouldReachTheCallerWhenStoringTheRemainingThreadsFails() {
        stubTheSixthThread();
        // A pull request deleted while GitHub answered: its threads cannot be stored.
        var deleted = new PullRequest();
        deleted.setId(Long.MAX_VALUE);
        deleted.setNumber(NUMBER);
        deleted.setRepository(context.getBean(RepositoryRepository.class)
                .findByIdWithOrganization(repositoryId)
                .orElseThrow());

        assertThatThrownBy(() -> reviewComments.syncRemainingThreads(workspaceId, deleted, "after-five"))
                .isInstanceOf(DataAccessException.class);
    }

    /** A sync reads the rest of a pull request's conversation with no transaction open, then stores it. */
    @Test
    void shouldAskGitHubWithNoTransactionOpenWhenAConversationHasMorePages() {
        stubPage("GetRepositoryPullRequests", pullRequestWithAConversationPage());
        stubTheSixthThread();
        stubTheConversation(conversationPage(base + 200, false));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        assertThat(askedInTransaction)
                .as("the second thread page, then the second conversation page, each with no transaction open")
                .containsExactly(false, false);
        assertThat(issueComments(base + 200)).isEqualTo(1);
    }

    /** The history can be the first to store an old command. It starts no review, on the first page or a later one. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLetOnlyTheSyncStartAReviewForAStoredCommand(boolean history) {
        var pull = pullRequestWithAConversationPage();
        pull.getComments().setNodes(List.of(command(base + 201)));
        stubPage(history ? "GetRepositoryPullRequestsHistorical" : "GetRepositoryPullRequests", pull);
        stubNoIssues();
        stubTheSixthThread();
        stubTheConversation(answer(
                "repository.pullRequest",
                Map.of(
                        "headRefOid",
                        Objects.requireNonNull(pull.getHeadRefOid()),
                        "comments",
                        commandList(command(base + 202)))));

        if (history) runBackfill();
        else sync.syncForRepository(workspaceId, repositoryId, null, null);

        assertThat(issueComments(base + 201) + issueComments(base + 202)).isEqualTo(2);
        var reads = ArgumentCaptor.forClass(CommentRead.class);
        verify(comments, times(2)).process(any(), eq(NUMBER), any(), reads.capture());
        assertThat(reads.getAllValues())
                .extracting(read ->
                        read.canRecover(1L, "/hephaestus review", AT.toInstant(), AT.toInstant(), pull.getHeadRefOid()))
                .containsExactly(!history, !history);
    }

    private static GHIssueComment command(long nativeId) {
        var comment = new GHIssueComment();
        comment.setId("IC_" + nativeId);
        comment.setFullDatabaseId(BigInteger.valueOf(nativeId));
        comment.setBody("/hephaestus review");
        comment.setUrl(URI.create("https://example.com/repo/pull/42#issuecomment-" + nativeId));
        comment.setCreatedAt(AT);
        comment.setUpdatedAt(AT);
        return comment;
    }

    private static GHIssueCommentConnection commandList(GHIssueComment comment) {
        var list = new GHIssueCommentConnection();
        list.setNodes(List.of(comment));
        list.setTotalCount(2);
        list.setPageInfo(page(false, null));
        return list;
    }

    /** A conversation page that fails after another was read leaves the comments already read stored. */
    @Test
    void shouldStoreTheCommentsAlreadyReadWhenALaterConversationPageFails() {
        stubPage("GetRepositoryPullRequests", pullRequestWithAConversationPage());
        stubTheSixthThread();
        stubTheConversation(
                conversationPage(base + 300, true), new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        assertThat(issueComments(base + 300)).isEqualTo(1);
    }

    @Test
    void shouldStoreTheCommentPrefixWhenTheInstallationRefusesTheNextPage() {
        stubPage("GetRepositoryPullRequests", pullRequestWithAConversationPage());
        stubTheSixthThread();
        stubTheConversation(
                conversationPage(base + 400, true), new GitHubContent.Failed(new GitHubContent.Refused(17L)));

        assertThatThrownBy(() -> sync.syncForRepository(workspaceId, repositoryId, null, null))
                .isInstanceOfSatisfying(
                        InstallationRefusedException.class,
                        failure -> assertThat(failure.getInstallationId()).isEqualTo(17L));
        assertThat(issueComments(base + 400)).isOne();
        verify(content, times(2)).read(any(), eq("GetPullRequestComments"), any(), any());
    }

    private long issueComments(long nativeId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM github.comment m WHERE m.server_id=? AND m.native_id = ?",
                Long.class,
                serverId,
                nativeId));
    }

    /** The conversation continues past the embedded page; each request answers with the next of the given pages. */
    private void stubTheConversation(GitHubContent.Answer... pages) {
        var answers = new ArrayDeque<>(List.of(pages));
        when(content.read(any(), eq("GetPullRequestComments"), any(), any())).thenAnswer(invocation -> {
            askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return answers.remove();
        });
    }

    private GitHubContent.Data conversationPage(long nativeId, boolean more) {
        var comment = new GHIssueComment();
        comment.setId("IC_" + nativeId);
        comment.setFullDatabaseId(BigInteger.valueOf(nativeId));
        comment.setBody("A conversation comment");
        comment.setUrl(URI.create("https://example.com/repo/pull/42#issuecomment-" + nativeId));
        comment.setCreatedAt(AT);
        comment.setUpdatedAt(AT);
        var connection = new GHIssueCommentConnection();
        connection.setNodes(List.of(comment));
        connection.setTotalCount(3);
        connection.setPageInfo(page(more, "after-" + nativeId));
        var data = Map.of("repository", Map.of("pullRequest", Map.of("comments", connection)));
        return new GitHubContent.Data(
                context.getBean(GitHubGraphQlConfig.class).mapper().writeValueAsString(data), List.of());
    }

    private static GHPullRequest pullRequestWithAConversationPage() {
        var pr = pullRequest();
        pr.getComments().setTotalCount(3);
        pr.getComments().setPageInfo(page(true, "after-embedded"));
        return pr;
    }

    private void assertTheRestWasAskedForOutsideTransactionsAndStored() {
        assertThat(askedInTransaction)
                .as("the first thread's second comment page, then the second thread page, each with no transaction"
                        + " open")
                .containsExactly(false, false);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM github.review_comment m WHERE m.server_id=? AND m.native_id = ?",
                        Long.class,
                        serverId,
                        base + 100))
                .as("the comment from the second page is stored")
                .isEqualTo(1L);
    }

    /** The first thread's comments continue on a second page, which holds one reply. */
    private void stubTheRestOfTheFirstThread() {
        var reply = comment("C_1_reply", base + 100, "src/file1.ts");
        reply.setReplyTo(comment("C_1", base + 1, "src/file1.ts"));
        var rest = new GHPullRequestReviewCommentConnection();
        rest.setNodes(List.of(reply));
        rest.setTotalCount(2);
        rest.setPageInfo(page(false, null));
        answerRecordingTheTransaction("GetThreadComments", answer("node.comments", rest));
    }

    /** The thread list continues on a second page, which holds the sixth thread. */
    private void stubTheSixthThread() {
        var sixth = new GHPullRequestReviewThreadConnection();
        sixth.setNodes(List.of(thread(6, false)));
        sixth.setTotalCount(6);
        sixth.setPageInfo(page(false, null));
        answerRecordingTheTransaction(
                "GetPullRequestReviewComments", answer("repository.pullRequest.reviewThreads", sixth));
    }

    private void answerRecordingTheTransaction(String document, GitHubContent.Data answer) {
        when(content.read(any(), eq(document), any(), any())).thenAnswer(invocation -> {
            askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return answer;
        });
    }

    private void stubPullRequestPage() {
        stubPage("GetRepositoryPullRequests", pullRequest());
    }

    private RequestSpec stubPage(String document, GHPullRequest... pulls) {
        var spec = mock(RequestSpec.class);
        when(client.documentName(document)).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        var connection = new GHPullRequestConnection();
        connection.setNodes(List.of(pulls));
        connection.setTotalCount(pulls.length);
        connection.setPageInfo(page(false, null));
        var response = valid("repository.pullRequests", GHPullRequestConnection.class, connection);
        when(spec.execute()).thenReturn(Mono.just(response));
        return spec;
    }

    private static ClientGraphQlResponse pullPage(GHPullRequest pullRequest, boolean more) {
        var connection = new GHPullRequestConnection();
        connection.setNodes(List.of(pullRequest));
        connection.setTotalCount(more ? 2 : 1);
        connection.setPageInfo(page(more, more ? "next" : null));
        return valid("repository.pullRequests", GHPullRequestConnection.class, connection);
    }

    /** The connection of the workspace, which a review pins and compares before it reads the repository. */
    private WorkspaceConnectionRef integration() {
        long connectionId = Objects.requireNonNull(connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .orElseThrow()
                .getId());
        return new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, connectionId);
    }

    private void stubThreadPagerHittingACriticalRateLimit() {
        when(content.read(any(), eq("GetPullRequestReviewComments"), any(), any()))
                .thenAnswer(invocation -> {
                    critical.set(true);
                    return limited();
                });
    }

    private static <T> ClientGraphQlResponse valid(String path, Class<T> type, T entity) {
        var response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(true);
        lenient().when(response.getErrors()).thenReturn(List.of());
        var field = mock(ClientResponseField.class);
        when(response.field(path)).thenReturn(field);
        when(field.toEntity(type)).thenReturn(entity);
        // Each mocked page says whether more follow; the value comes from the entity.
        var nextPageFlag = mock(ClientResponseField.class);
        lenient().when(nextPageFlag.getValue()).thenReturn(false);
        lenient().when(response.field(endsWith(".pageInfo.hasNextPage"))).thenReturn(nextPageFlag);
        return response;
    }

    private static GHPageInfo page(boolean more, @Nullable String cursor) {
        var info = new GHPageInfo();
        info.setHasNextPage(more);
        if (cursor != null) info.setEndCursor(cursor);
        return info;
    }

    private static GHPullRequest pullRequest() {
        var pr = new GHPullRequest();
        pr.setId("PR_node");
        pr.setFullDatabaseId(BigInteger.valueOf(base));
        pr.setNumber(NUMBER);
        pr.setTitle("Work");
        pr.setState(GHPullRequestState.OPEN);
        pr.setCreatedAt(AT);
        pr.setUpdatedAt(AT);
        pr.setBaseRefName("main");
        pr.setHeadRefName("feature");
        pr.setBaseRefOid("b".repeat(40));
        pr.setHeadRefOid("a".repeat(40));
        pr.setUrl(URI.create("https://example.com/repo/pull/42"));
        var comments = new GHIssueCommentConnection();
        comments.setNodes(List.of());
        comments.setTotalCount(0);
        comments.setPageInfo(page(false, null));
        pr.setComments(comments);
        var reviews = new GHPullRequestReviewConnection();
        reviews.setNodes(List.of());
        reviews.setTotalCount(0);
        reviews.setPageInfo(page(false, null));
        pr.setReviews(reviews);
        var threadConnection = new GHPullRequestReviewThreadConnection();
        threadConnection.setNodes(new ArrayList<>(IntStream.rangeClosed(1, 5)
                .mapToObj(index -> thread(index, true))
                .toList()));
        threadConnection.setTotalCount(6);
        threadConnection.setPageInfo(page(true, "after-five"));
        pr.setReviewThreads(threadConnection);
        return pr;
    }

    private static GHPullRequest pullRequestWithAThreadCommentPage() {
        var pr = pullRequest();
        var first = Objects.requireNonNull(pr.getReviewThreads().getNodes())
                .getFirst()
                .getComments();
        first.setTotalCount(2);
        first.setPageInfo(page(true, "after-first-comment"));
        return pr;
    }

    private static GHPullRequestReviewThread thread(int index, boolean resolved) {
        var thread = new GHPullRequestReviewThread();
        thread.setId("T_" + index);
        thread.setPath("src/file" + index + ".ts");
        thread.setLine(1);
        thread.setIsResolved(resolved);
        thread.setIsOutdated(false);
        var comments = new GHPullRequestReviewCommentConnection();
        comments.setNodes(List.of(comment("C_" + index, base + index, "src/file" + index + ".ts")));
        comments.setTotalCount(1);
        comments.setPageInfo(page(false, null));
        thread.setComments(comments);
        return thread;
    }

    private static GHPullRequestReviewComment comment(String id, long databaseId, String path) {
        var comment = new GHPullRequestReviewComment();
        comment.setState(GHPullRequestReviewCommentState.SUBMITTED);
        comment.setId(id);
        comment.setFullDatabaseId(BigInteger.valueOf(databaseId));
        comment.setBody("Please change this " + id);
        comment.setPath(path);
        comment.setDiffHunk("@@ -1 +1 @@");
        comment.setCreatedAt(AT);
        comment.setUpdatedAt(AT);
        return comment;
    }
}
