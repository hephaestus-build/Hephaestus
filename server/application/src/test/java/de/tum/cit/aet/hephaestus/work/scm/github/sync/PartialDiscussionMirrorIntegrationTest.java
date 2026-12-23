package de.tum.cit.aet.hephaestus.work.scm.github.sync;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITHUB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmCaptureFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueEvidenceVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlPaginationHelper;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubDiscussionReader;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.backfill.BackfillPageObserver;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.backfill.GitHubBackfillRepair;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.backfill.GitHubHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.spi.BackfillStateProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.math.BigInteger;
import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real sync and the real capture, with only the provider stubbed: what the mirror holds and what capture says about
 * it when a list was not read to its end.
 */
class PartialDiscussionMirrorIntegrationTest extends BaseIntegrationTest {
    private static final int NUMBER = 42;
    private static final OffsetDateTime AT = OffsetDateTime.of(2025, 1, 3, 10, 0, 0, 0, ZoneOffset.UTC);

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ReviewThreadContentSource threadSource;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private IdentityProviderRepository providers;

    // A plain mock, not a @MockitoBean: the services below are built over it, so the shared context stays unchanged.
    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
    private GitHubPullRequestSyncService sync;
    private GitHubPullRequestReviewCommentSyncService reviewComments;
    private GitHubHistoricalBackfillService backfill;
    private final AtomicBoolean critical = new AtomicBoolean();
    // Whether a transaction was open each time GitHub was asked for the rest of a list.
    private final List<Boolean> askedInTransaction = new ArrayList<>();
    private long workspaceId;
    private long repositoryId;
    private long monitorId;
    private static long base;
    private String repositoryName = "";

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
        // The workspace's own connection names this provider, and the backfill finds repositories through it.
        long providerId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        // Native ids of this test alone: other tests share the github.com provider.
        base = 1_000_000L + (unique.hashCode() & 0xfffffL) * 1_000L;
        String name = "partial/" + unique;
        repositoryName = name;
        repositoryId = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO repository(native_id,provider_id,name,name_with_owner,is_private,is_archived,is_disabled,html_url,pushed_at,visibility)
                VALUES (?,?,'repo',?,false,false,false,'https://example.com/repo',now(),'PUBLIC') RETURNING id
                """, Long.class, base, providerId, name));
        var monitor = WorkspaceTestFixtures.repositoryMonitor(workspace, name, base);
        monitorId = Objects.requireNonNull(monitors.saveAndFlush(monitor).getId());

        when(clients.forScope(workspaceId)).thenReturn(client);
        lenient().when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        lenient().when(clients.isRateLimitCritical(workspaceId)).thenAnswer(invocation -> critical.get());
        lenient().when(client.documentName(anyString())).thenAnswer(invocation -> mock(RequestSpec.class));
        wireServicesOverTheStubbedProvider();
    }

    private void wireServicesOverTheStubbedProvider() {
        var properties = context.getBean(GitHubSyncProperties.class);
        var classifier = context.getBean(GitHubExceptionClassifier.class);
        var coordinator = context.getBean(GitHubGraphQlSyncCoordinator.class);
        var repositories = context.getBean(RepositoryRepository.class);
        var closingIssues =
                new GitHubClosingIssueClient(clients, properties, new GraphQlPaginationHelper(clients, coordinator));
        var reviews = transactional(
                GitHubPullRequestReviewSyncService.class,
                new GitHubPullRequestReviewSyncService(
                        clients,
                        context.getBean(GitHubPullRequestReviewProcessor.class),
                        properties,
                        classifier,
                        coordinator,
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager))));
        reviewComments = transactional(
                GitHubPullRequestReviewCommentSyncService.class,
                new GitHubPullRequestReviewCommentSyncService(
                        threads,
                        clients,
                        context.getBean(GitHubPullRequestReviewCommentProcessor.class),
                        context.getBean(GitHubUserProcessor.class),
                        properties,
                        classifier,
                        coordinator,
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager))));
        var issueComments = transactional(
                GitHubIssueCommentSyncService.class,
                new GitHubIssueCommentSyncService(
                        clients,
                        context.getBean(GitHubIssueCommentProcessor.class),
                        properties,
                        classifier,
                        coordinator,
                        repositories,
                        SourceWritesFixture.over(new TransactionTemplate(transactionManager))));
        var transactions = new TransactionTemplate(transactionManager);
        sync = new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                context.getBean(GitHubPullRequestProcessor.class),
                closingIssues,
                reviews,
                reviewComments,
                context.getBean(GitHubIssueCommentProcessor.class),
                issueComments,
                SourceWritesFixture.over(transactions),
                properties,
                context.getBean(SyncSchedulerProperties.class),
                classifier,
                coordinator);
        backfill = new GitHubHistoricalBackfillService(
                context.getBean(SyncTargetProvider.class),
                context.getBean(BackfillStateProvider.class),
                context.getBean(SyncSchedulerProperties.class),
                properties,
                clients,
                context.getBean(GitHubIssueProcessor.class),
                context.getBean(GitHubIssueCommentProcessor.class),
                context.getBean(GitHubPullRequestProcessor.class),
                closingIssues,
                context.getBean(GitHubPullRequestReviewProcessor.class),
                reviews,
                reviewComments,
                issueComments,
                pullRequests,
                repositories,
                SourceWritesFixture.over(transactions),
                context.getBean("monitoringExecutor", Executor.class),
                context.getBean(ActivityLedgerRepair.class),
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
                INSERT INTO issue(issue_type,native_id,provider_id,repository_id,number,title,state,comments_count,is_locked,created_at,updated_at)
                SELECT 'ISSUE',? + n,r.provider_id,r.id,n,'Closing target','OPEN',0,false,now(),now()
                FROM repository r CROSS JOIN generate_series(101,151) AS numbers(n) WHERE r.id=?
                """, base + 10000, repositoryId);
        stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestClosingIssues")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        answerRecordingTheTransaction(
                spec,
                valid("node.closingIssuesReferences", GHIssueConnection.class, closingReferences(151, 151, false)));

        SyncResult result =
                sync.syncForRepository(workspaceId, repositoryId, null, null).result();

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        long pullId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(pullRequests.findClosingIssuesById(pullId))
                .extracting(Issue::getNumber)
                .containsExactlyInAnyOrderElementsOf(
                        IntStream.rangeClosed(101, 151).boxed().toList());
        assertThat(askedInTransaction).containsExactly(false);
    }

    @Test
    void shouldLeaveThePullRequestPageUnwrittenWhenClosingReferencesCannotBeCompleted() {
        stubPage("GetRepositoryPullRequests", pullRequestWithClosingReferences());
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestClosingIssues")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        when(spec.execute()).thenReturn(Mono.error(new IllegalStateException("unavailable")));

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
        var repository = context.getBean(RepositoryRepository.class)
                .findByIdWithOrganization(repositoryId)
                .orElseThrow();
        var pull = new PullRequest();
        pull.setProviderId(repository.getProviderId());
        pull.setRepository(repository);
        pull.setNativeId(base);
        pull.setNumber(NUMBER);
        pull.setTitle("Work");
        pull.setHtmlUrl("https://example.com/repo/pull/42");
        pull.setState(Issue.State.OPEN);
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setCommentsCount(0);
        pull.setCreatedAt(AT.toInstant());
        pull.setUpdatedAt(AT.toInstant());
        return pullRequests.saveAndFlush(pull);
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
                SourceWritesFixture.over(new TransactionTemplate(transactionManager)));
    }

    @Test
    void shouldRequireEveryDiscussionListWhenTheWebhookReportsNoComments() {
        var pull = openedPullRequest();
        long id = pull.getId();
        var target = ScmDiscussionSource.Target.of(pull);
        var reader = discussionReader();
        var empty = Map.of("nodes", List.of(), "totalCount", 0, "pageInfo", Map.of("hasNextPage", false));
        var more = Map.of("nodes", List.of(), "totalCount", 1, "pageInfo", Map.of("hasNextPage", true));
        var unfinishedThread = Map.of(
                "nodes", List.of(Map.of("comments", more)), "totalCount", 1, "pageInfo", Map.of("hasNextPage", false));
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestDiscussion")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        for (var incomplete : List.of(
                Map.of("comments", empty, "reviewThreads", empty),
                Map.of("comments", empty, "reviews", more, "reviewThreads", empty),
                Map.of("comments", empty, "reviews", empty, "reviewThreads", unfinishedThread))) {
            answerRecordingTheTransaction(
                    spec, GraphQlResponses.of(Map.of("repository", Map.of("pullRequest", incomplete)), List.of()));
            reader.read(workspaceId, target);
            assertThat(jdbc.queryForObject(
                            "SELECT discussion_read_whole IS TRUE FROM issue WHERE id = ?", Boolean.class, id))
                    .isFalse();
        }

        var complete = Map.of("comments", empty, "reviews", empty, "reviewThreads", empty);
        answerRecordingTheTransaction(
                spec, GraphQlResponses.of(Map.of("repository", Map.of("pullRequest", complete)), List.of()));
        reader.read(workspaceId, target);

        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM issue WHERE id = ?", Boolean.class, id))
                .isTrue();
        assertThat(threadCapture(id).completeness())
                .containsEntry(ReviewThreadContentSource.KIND, SourceCompleteness.COMPLETE);
        assertThat(askedInTransaction).isNotEmpty().containsOnly(false);
    }

    private static Map<String, Object> message(long id, String body) {
        return new HashMap<>(Map.of(
                "id",
                "node_" + id,
                "fullDatabaseId",
                id,
                "body",
                body,
                "createdAt",
                AT.toString(),
                "updatedAt",
                AT.toString(),
                "url",
                "https://example.com/repo/discussion/" + id));
    }

    private static Map<String, Object> pageOf(List<?> nodes) {
        return new HashMap<>(
                Map.of("nodes", nodes, "totalCount", nodes.size(), "pageInfo", Map.of("hasNextPage", false)));
    }

    private void answerDiscussion(String document, String field, Map<String, ?> result) {
        assertVendorCouldReturn(GITHUB, document, "repository." + field, result);
        var spec = mock(RequestSpec.class);
        when(client.documentName(document)).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        answerRecordingTheTransaction(
                spec, GraphQlResponses.of(Map.of("repository", Map.of(field, result)), List.of()));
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
        var review = message(base + 2, "Ready to merge");
        review.put("state", "APPROVED");
        review.put("submittedAt", AT.toString());
        var comments = IntStream.rangeClosed(3, 5)
                .mapToObj(index -> {
                    var comment = message(base + index, "Inline comment " + index);
                    comment.put("path", "src/App.java");
                    comment.put("line", 1);
                    comment.put("diffHunk", "@@ -1 +1 @@");
                    if (index > 3)
                        comment.put("replyTo", Map.of("id", "node_" + (base + 3), "fullDatabaseId", base + 3));
                    return comment;
                })
                .toList();
        var message = message(base + 1, "Run both examples");
        var replies = pageOf(scenario.equals("empty_thread") ? List.of() : comments);
        if (scenario.equals("short")) replies.put("totalCount", comments.size() + 1);
        if (scenario.equals("reply")) comments.getLast().remove("fullDatabaseId");
        if (scenario.equals("review")) review.remove("fullDatabaseId");
        if (scenario.equals("comment")) message.remove("fullDatabaseId");
        var thread = Map.of(
                "id",
                "thread_" + base,
                "path",
                "src/App.java",
                "line",
                1,
                "isResolved",
                false,
                "isOutdated",
                false,
                "isCollapsed",
                false,
                "comments",
                replies);
        answerDiscussion(
                "GetPullRequestDiscussion",
                "pullRequest",
                Map.of(
                        "comments", pageOf(List.of(message)),
                        "reviews", pageOf(List.of(review)),
                        "reviewThreads", pageOf(List.of(thread))));

        var outcome = discussionReader().read(workspaceId, ScmDiscussionSource.Target.of(pull));

        assertThat(outcome).isEqualTo(expected);
        var storedPull = pullRequests.findById(id).orElseThrow();
        assertThat(storedPull.getDiscussionUnstoredNotes()).isNull();
        if (expected == Outcome.NOTE_NOT_STORED)
            assertThat(storedPull.getDiscussionReadWhole()).isFalse();
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM issue WHERE id = ?", Boolean.class, id))
                .isEqualTo(complete);
        assertThat(jdbc.queryForList("SELECT body FROM issue_comment WHERE issue_id=?", String.class, id))
                .containsExactlyElementsOf(storedComments == 1 ? List.of("Run both examples") : List.of());
        assertThat(jdbc.queryForList("SELECT body FROM pull_request_review WHERE pull_request_id=?", String.class, id))
                .containsExactlyElementsOf(storedReviews == 1 ? List.of("Ready to merge") : List.of());
        assertThat(threads.findRecentIdsByPullRequestId(id, Pageable.unpaged())).hasSize(storedInline > 0 ? 1 : 0);
        assertThat(jdbc.queryForList(
                        "SELECT body FROM pull_request_review_comment WHERE pull_request_id=? ORDER BY native_id",
                        String.class,
                        id))
                .containsExactlyElementsOf(List.of("Inline comment 3", "Inline comment 4", "Inline comment 5")
                        .subList(0, storedInline));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review_comment WHERE pull_request_id=?"
                                + " AND in_reply_to_id IS NOT NULL",
                        Long.class,
                        id))
                .isEqualTo(Math.max(0L, storedInline - 1L));
        var metadata = JsonMapper.builder().build().createObjectNode();
        metadata.put("repository_id", repositoryId);
        metadata.put("repository_full_name", repositoryName);
        metadata.put("pull_request_id", id);
        metadata.put("pr_number", NUMBER);
        var capture = ScmCaptureFixtures.context(metadata, false, integration());
        var sources = ScmDiscussionSource.PULL_REQUEST;
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var inline = context.getBean(PullRequestContentSource.class)
                    .capture(capture, Set.of(PullRequestContentSource.COMMENTS));
            var general =
                    context.getBean(GeneralReviewCommentContentSource.class).capture(capture, sources);
            var threadsRead = threadSource.capture(capture, sources);
            for (var part : List.of(inline, general, threadsRead)) {
                assertThat(part.completeness().values())
                        .containsExactly(complete ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
                if (!complete)
                    assertThat(part.captureLimitations().values())
                            .containsExactly(List.of("DISCUSSION_NOT_READ_WHOLE"));
            }
        });
    }

    @ParameterizedTest
    @CsvSource({"WHOLE, false", "WHOLE, true", "PARTIAL_MORE_PAGES, false", "NOTE_NOT_STORED, false"})
    void shouldSupplyTheGitHubIssueCountOnlyAfterTheLastCommentPage(Outcome expected, boolean known) {
        boolean complete = expected == Outcome.WHOLE;
        var repository = context.getBean(RepositoryRepository.class)
                .findByIdWithOrganization(repositoryId)
                .orElseThrow();
        var issues = context.getBean(IssueRepository.class);
        var issue = new Issue();
        issue.setProviderId(repository.getProviderId());
        issue.setRepository(repository);
        issue.setNativeId(base);
        issue.setNumber(NUMBER);
        issue.setTitle("Work");
        issue.setState(Issue.State.OPEN);
        issue.setCreatedAt(AT.toInstant());
        issue.setUpdatedAt(AT.toInstant());
        issue.setHtmlUrl("https://example.com/repo/issues/42");
        if (known) issue.setCommentsCount(1);
        var saved = issues.saveAndFlush(issue);
        long id = saved.getId();
        var comment = message(base + 1, "Run both examples");
        if (expected == Outcome.NOTE_NOT_STORED) comment.remove("fullDatabaseId");
        var page = pageOf(List.of(comment));
        if (expected == Outcome.PARTIAL_MORE_PAGES) {
            page.put("totalCount", 2);
            page.put("pageInfo", Map.of("hasNextPage", true));
        }
        answerDiscussion("GetIssueComments", "issue", Map.of("comments", page));

        var outcome = discussionReader().read(workspaceId, ScmDiscussionSource.Target.of(saved));

        assertThat(outcome).isEqualTo(expected);
        assertThat(jdbc.queryForList("SELECT body FROM issue_comment WHERE issue_id=?", String.class, id))
                .containsExactlyElementsOf(complete ? List.of("Run both examples") : List.of());
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var stored = issues.findByIdWithRepository(id).orElseThrow();
            assertThat(stored.getDiscussionUnstoredNotes()).isNull();
            if (!complete) assertThat(stored.getCommentsCount()).isNull();
            else assertThat(stored.getCommentsCount()).isOne();
            var metadata = JsonMapper.builder().build().createObjectNode();
            metadata.put("repository_id", repositoryId);
            metadata.put("issue_id", id);
            var version = context.getBean(IssueEvidenceVersion.class).of(ScmEventPayload.IssueData.from(stored));
            var capture =
                    ScmCaptureFixtures.withVersion(ScmCaptureFixtures.context(metadata, true, integration()), version);
            var kind = IssueContentSource.COMMENTS;
            var result = context.getBean(IssueContentSource.class).capture(capture, Set.of(kind));
            assertThat(result.completeness())
                    .containsEntry(kind, complete ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
            if (!complete)
                assertThat(result.captureLimitations()).containsEntry(kind, List.of("COMMENT_COUNT_UNKNOWN"));
        });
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

        assertThat(threadCapture(pullRequestId).completeness().get(ReviewThreadContentSource.KIND))
                .as("five of six threads are not the whole record")
                .isEqualTo(SourceCompleteness.PARTIAL);
    }

    /** A backfill reads the lists past their first page too, instead of leaving them to a sync that may never come. */
    @Test
    void shouldReadEveryThreadAndCaptureThemWholeWhenABackfilledListHasMorePages() {
        stubPage("GetRepositoryPullRequestsHistorical", pullRequestWithAThreadCommentPage());
        stubTheRestOfTheFirstThread();
        var noIssues = new GHIssueConnection();
        noIssues.setNodes(List.of());
        noIssues.setTotalCount(0);
        noIssues.setPageInfo(page(false, null));
        var issueSpec = mock(RequestSpec.class);
        when(client.documentName("GetRepositoryIssuesHistorical")).thenReturn(issueSpec);
        when(issueSpec.variable(anyString(), any())).thenReturn(issueSpec);
        var issues = valid("repository.issues", GHIssueConnection.class, noIssues);
        when(issueSpec.execute()).thenReturn(Mono.just(issues));
        stubTheSixthThread();

        backfill.runBackfillBatch(
                SyncTargetTestBuilder.syncTarget()
                        .id(monitorId)
                        .scopeId(workspaceId)
                        .repositoryNameWithOwner(repositoryName)
                        .issueBackfillHighWaterMark(0)
                        .issueBackfillCheckpoint(0)
                        .build(),
                10,
                BackfillPageObserver.NOOP);

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .hasSize(6);
        assertThat(threadCapture(pullRequestId).completeness().get(ReviewThreadContentSource.KIND))
                .isEqualTo(SourceCompleteness.COMPLETE);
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

    /** A thread page that fails after another was read leaves the threads already read stored, and says it stopped. */
    @Test
    void shouldStoreTheThreadsAlreadyReadWhenALaterThreadPageFails() {
        stubPullRequestPage();
        var sixth = new GHPullRequestReviewThreadConnection();
        sixth.setNodes(List.of(thread(6, false)));
        sixth.setTotalCount(7);
        sixth.setPageInfo(page(true, "after-six"));
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestReviewComments")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        var pager = valid("repository.pullRequest.reviewThreads", GHPullRequestReviewThreadConnection.class, sixth);
        when(spec.execute())
                .thenReturn(Mono.just(pager))
                .thenReturn(Mono.error(new IllegalStateException("GitHub answered nothing usable")));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        long pullRequestId = pullRequests
                .findByRepositoryIdAndNumber(repositoryId, NUMBER)
                .orElseThrow()
                .getId();
        assertThat(threads.findRecentIdsByPullRequestId(pullRequestId, Pageable.unpaged()))
                .as("the five embedded threads and the sixth from the page that arrived")
                .hasSize(6);
        assertThat(threadCapture(pullRequestId).completeness().get(ReviewThreadContentSource.KIND))
                .isEqualTo(SourceCompleteness.PARTIAL);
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
        stubTheConversation(Mono.just(conversationPage(base + 200, false)));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        assertThat(askedInTransaction)
                .as("the second thread page, then the second conversation page, each with no transaction open")
                .containsExactly(false, false);
        assertThat(issueComments(base + 200)).isEqualTo(1);
    }

    /** A conversation page that fails after another was read leaves the comments already read stored. */
    @Test
    void shouldStoreTheCommentsAlreadyReadWhenALaterConversationPageFails() {
        stubPage("GetRepositoryPullRequests", pullRequestWithAConversationPage());
        stubTheSixthThread();
        stubTheConversation(
                Mono.just(conversationPage(base + 300, true)),
                Mono.error(new IllegalStateException("GitHub answered nothing usable")));

        sync.syncForRepository(workspaceId, repositoryId, null, null);

        assertThat(issueComments(base + 300)).isEqualTo(1);
    }

    private long issueComments(long nativeId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM issue_comment WHERE native_id = ?", Long.class, nativeId));
    }

    /** The conversation continues past the embedded page; each request answers with the next of the given pages. */
    private void stubTheConversation(Mono<ClientGraphQlResponse> first, Mono<ClientGraphQlResponse> rest) {
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestComments")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        var answers = new ArrayDeque<>(List.of(first, rest));
        when(spec.execute()).thenAnswer(invocation -> {
            askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return answers.size() > 1 ? answers.poll() : answers.peek();
        });
    }

    private void stubTheConversation(Mono<ClientGraphQlResponse> only) {
        stubTheConversation(only, only);
    }

    private ClientGraphQlResponse conversationPage(long nativeId, boolean more) {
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
        return valid("repository.pullRequest.comments", GHIssueCommentConnection.class, connection);
    }

    private static GHPullRequest pullRequestWithAConversationPage() {
        var pr = pullRequest();
        pr.getComments().setTotalCount(3);
        pr.getComments().setPageInfo(page(true, "after-embedded"));
        return pr;
    }

    private void assertTheRestWasAskedForOutsideTransactionsAndStored() {
        assertThat(askedInTransaction)
                .as(
                        "the first thread's second comment page, then the second thread page, each with no transaction open")
                .containsExactly(false, false);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review_comment WHERE native_id = ?", Long.class, base + 100))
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
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetThreadComments")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        answerRecordingTheTransaction(spec, valid("node.comments", GHPullRequestReviewCommentConnection.class, rest));
    }

    /** The thread list continues on a second page, which holds the sixth thread. */
    private void stubTheSixthThread() {
        var sixth = new GHPullRequestReviewThreadConnection();
        sixth.setNodes(List.of(thread(6, false)));
        sixth.setTotalCount(6);
        sixth.setPageInfo(page(false, null));
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestReviewComments")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        answerRecordingTheTransaction(
                spec, valid("repository.pullRequest.reviewThreads", GHPullRequestReviewThreadConnection.class, sixth));
    }

    private void answerRecordingTheTransaction(RequestSpec spec, ClientGraphQlResponse response) {
        when(spec.execute()).thenAnswer(invocation -> {
            askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Mono.just(response);
        });
    }

    private void stubPullRequestPage() {
        stubPage("GetRepositoryPullRequests", pullRequest());
    }

    private void stubPage(String document, GHPullRequest pullRequest) {
        var connection = new GHPullRequestConnection();
        connection.setNodes(List.of(pullRequest));
        connection.setTotalCount(1);
        connection.setPageInfo(page(false, null));
        var spec = mock(RequestSpec.class);
        when(client.documentName(document)).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        var response = valid("repository.pullRequests", GHPullRequestConnection.class, connection);
        when(spec.execute()).thenReturn(Mono.just(response));
    }

    /** The connection of the workspace, which a review pins and compares before it reads the repository. */
    private WorkspaceConnectionRef integration() {
        long connectionId = Objects.requireNonNull(connections
                .findActive(workspaceId, IntegrationKind.GITHUB)
                .orElseThrow()
                .getId());
        return new WorkspaceConnectionRef(IntegrationKind.GITHUB, workspaceId, null, connectionId);
    }

    private CaptureContribution threadCapture(long pullRequestId) {
        var metadata = JsonMapper.builder().build().createObjectNode();
        metadata.put("repository_id", repositoryId);
        metadata.put("pull_request_id", pullRequestId);
        return threadSource.capture(
                ScmCaptureFixtures.context(metadata, false, integration()), Set.of(ReviewThreadContentSource.KIND));
    }

    private void stubThreadPagerHittingACriticalRateLimit() {
        var spec = mock(RequestSpec.class);
        when(client.documentName("GetPullRequestReviewComments")).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        var pager = mock(ClientGraphQlResponse.class);
        lenient().when(pager.isValid()).thenReturn(true);
        when(spec.execute()).thenReturn(Mono.just(pager));
        doAnswer(invocation -> {
                    critical.set(true);
                    return null;
                })
                .when(clients)
                .trackRateLimit(eq(workspaceId), eq(pager));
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
        thread.setIsCollapsed(false);
        var comments = new GHPullRequestReviewCommentConnection();
        comments.setNodes(List.of(comment("C_" + index, base + index, "src/file" + index + ".ts")));
        comments.setTotalCount(1);
        comments.setPageInfo(page(false, null));
        thread.setComments(comments);
        return thread;
    }

    private static GHPullRequestReviewComment comment(String id, long databaseId, String path) {
        var comment = new GHPullRequestReviewComment();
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
