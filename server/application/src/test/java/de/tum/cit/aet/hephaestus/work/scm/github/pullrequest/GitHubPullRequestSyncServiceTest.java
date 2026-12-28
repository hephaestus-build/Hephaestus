package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.math.BigInteger;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.data.domain.Limit;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/**
 * Focuses on PR conversation (top-level) comments. These are the same {@code IssueComment} entity
 * as issue comments, but GitHub's {@code repository.issues} connection — the issue sync's source —
 * excludes pull requests, so the PR sync is the only path that can observe them. Otherwise a PR
 * conversation comment reaches the mirror only via the non-redeliverable {@code issue_comment}
 * webhook, making a dropped one permanently unrecoverable.
 */
class GitHubPullRequestSyncServiceTest extends BaseUnitTest {

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitHubPullRequestProcessor pullRequestProcessor;

    @Mock
    private GitHubPullRequestReviewSyncService reviewSyncService;

    @Mock
    private GitHubPullRequestReviewCommentSyncService reviewCommentSyncService;

    @Mock
    private GitHubIssueCommentProcessor issueCommentProcessor;

    @Mock
    private GitHubIssueCommentSyncService issueCommentSyncService;

    @Mock
    private TransactionTemplate transactionTemplate;

    @Mock
    private GitHubSyncProperties syncProperties;

    @Mock
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private GitHubGraphQlSyncCoordinator graphQlSyncHelper;

    @Mock
    private HttpGraphQlClient graphQlClient;

    @Mock
    private RequestSpec requestSpec;

    private GitHubPullRequestSyncService service;

    private static final Long SCOPE_ID = 100L;
    private static final Long REPO_ID = 7L;
    private static final Long PR_ID = 500L;
    private static final int PR_NUMBER = 42;
    private static final String NAME_WITH_OWNER = "test-org/test-repo";

    @BeforeEach
    void setUp() {
        lenient()
                .when(exceptionClassifier.classifyWithDetails(any()))
                .thenReturn(ClassificationResult.of(Category.UNKNOWN, "test error"));

        lenient().when(syncProperties.extendedGraphqlTimeout()).thenReturn(Duration.ofSeconds(30));
        lenient().when(syncProperties.paginationThrottle()).thenReturn(Duration.ZERO);

        lenient().when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(graphQlClient);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(5000);
        lenient().when(graphQlClientProvider.isRateLimitCritical(SCOPE_ID)).thenReturn(false);

        // Run transaction callbacks inline so page processing actually executes.
        lenient().when(transactionTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback<?> callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });

        service = new GitHubPullRequestSyncService(
                repositoryRepository,
                pullRequestRepository,
                graphQlClientProvider,
                pullRequestProcessor,
                mock(GitHubClosingIssueClient.class),
                reviewSyncService,
                reviewCommentSyncService,
                issueCommentProcessor,
                issueCommentSyncService,
                SourceWritesFixture.over(transactionTemplate),
                syncProperties,
                new SyncSchedulerProperties(true, 7, "0 0 3 * * *", 15, null, null),
                exceptionClassifier,
                graphQlSyncHelper);
    }

    private Repository createRepository() {
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNameWithOwner(NAME_WITH_OWNER);
        return repository;
    }

    private PullRequest createPullRequest() {
        PullRequest pr = new PullRequest();
        pr.setId(PR_ID);
        pr.setNumber(PR_NUMBER);
        return pr;
    }

    private GHIssueComment createGHComment(long databaseId, String body) {
        GHIssueComment comment = new GHIssueComment();
        comment.setId("IC_node" + databaseId);
        comment.setFullDatabaseId(BigInteger.valueOf(databaseId));
        comment.setBody(body);
        comment.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        comment.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        return comment;
    }

    private GHIssueCommentConnection createCommentConnection(
            List<GHIssueComment> comments, int totalCount, boolean hasNextPage, @Nullable String endCursor) {
        GHIssueCommentConnection connection = new GHIssueCommentConnection();
        connection.setNodes(comments);
        connection.setTotalCount(totalCount);
        GHPageInfo pageInfo = new GHPageInfo();
        pageInfo.setHasNextPage(hasNextPage);
        if (endCursor != null) pageInfo.setEndCursor(endCursor);
        connection.setPageInfo(pageInfo);
        return connection;
    }

    private GHPullRequest createGHPullRequest(GHIssueCommentConnection comments) {
        GHPullRequest pr = new GHPullRequest();
        pr.setId("PR_node1");
        pr.setFullDatabaseId(BigInteger.valueOf(999L));
        pr.setNumber(PR_NUMBER);
        pr.setTitle("Test PR");
        pr.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
        pr.setComments(comments);
        return pr;
    }

    private GHPullRequestConnection stubSinglePrPage(GHPullRequest prNode) {
        GHPullRequestConnection connection = new GHPullRequestConnection();
        connection.setNodes(List.of(prNode));
        connection.setTotalCount(1);
        GHPageInfo pageInfo = new GHPageInfo();
        pageInfo.setHasNextPage(false);

        connection.setPageInfo(pageInfo);

        when(graphQlClient.documentName("GetRepositoryPullRequests")).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);

        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(true);
        ClientResponseField field = mock(ClientResponseField.class);
        when(response.field("repository.pullRequests")).thenReturn(field);
        when(field.toEntity(GHPullRequestConnection.class)).thenReturn(connection);
        when(requestSpec.execute()).thenReturn(Mono.just(response));

        when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(createRepository()));
        return connection;
    }

    @Test
    void shouldAbortAtThePageLimitAndReturnWhereTheNextRunResumes() {
        GHPullRequest node = createGHPullRequest(createCommentConnection(List.of(), 0, false, null));
        GHPullRequestConnection connection = stubSinglePrPage(node);
        connection.setTotalCount(MAX_PAGINATION_PAGES + 1);
        when(pullRequestProcessor.process(any(), any())).thenReturn(createPullRequest());
        connection.getPageInfo().setHasNextPage(true);
        connection.getPageInfo().setEndCursor("next");

        RecentSyncResult pass = service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

        assertThat(pass.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(pass.result().isCompleted()).isFalse();
        assertThat(pass.resumeCursor()).isEqualTo("next");
    }

    @Nested
    class SinglePullRequestRefresh {

        @Test
        void shouldReadOnePullRequestAgainAndProcessItWithTheSyncContext() {
            GHPullRequest prNode = createGHPullRequest(createCommentConnection(List.of(), 0, false, null));
            when(graphQlClient.documentName("GetPullRequestByNumber")).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
            when(response.isValid()).thenReturn(true);
            ClientResponseField field = mock(ClientResponseField.class);
            when(response.field("repository.pullRequest")).thenReturn(field);
            when(field.toEntity(GHPullRequest.class)).thenReturn(prNode);
            when(requestSpec.execute()).thenReturn(Mono.just(response));
            Repository repository = createRepository();
            when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(repository));
            when(pullRequestProcessor.process(any(), any())).thenReturn(createPullRequest());

            boolean refreshed = service.refreshPullRequest(SCOPE_ID, repository, PR_NUMBER, EventSteps.untracked());

            assertThat(refreshed).isTrue();
            verify(requestSpec).variable("number", PR_NUMBER);
            ArgumentCaptor<GitHubPullRequestDTO> captor = ArgumentCaptor.forClass(GitHubPullRequestDTO.class);
            verify(pullRequestProcessor).process(captor.capture(), any(ProcessingContext.class));
            assertThat(captor.getValue().number()).isEqualTo(PR_NUMBER);
        }

        @Test
        void shouldLeaveTheWebhookViewStandingWhenTheRefreshFails() {
            when(graphQlClient.documentName("GetPullRequestByNumber")).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.error(new IllegalStateException("GitHub is away")));

            boolean refreshed =
                    service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked());

            assertThat(refreshed).isFalse();
            verify(pullRequestProcessor, never()).process(any(), any());
        }
    }

    @Nested
    class UnknownCounts {

        @BeforeEach
        void githubIsAway() {
            when(graphQlClient.documentName("GetPullRequestByNumber")).thenReturn(requestSpec);
            when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.error(new IllegalStateException("GitHub is away")));
        }

        @Test
        void shouldReadEachListedPullRequestByNumberAlsoAfterOneFailed() {
            when(pullRequestRepository.findNumbersWithUnknownCounts(REPO_ID, Limit.of(20)))
                    .thenReturn(List.of(7, 9));

            service.readUnknownCounts(SCOPE_ID, createRepository());

            verify(requestSpec).variable("number", 7);
            verify(requestSpec).variable("number", 9);
        }

        @Test
        void shouldStopWhenTheRateLimitIsCritical() {
            when(pullRequestRepository.findNumbersWithUnknownCounts(REPO_ID, Limit.of(20)))
                    .thenReturn(List.of(7, 9));
            when(graphQlClientProvider.isRateLimitCritical(SCOPE_ID)).thenReturn(false, true);

            service.readUnknownCounts(SCOPE_ID, createRepository());

            verify(requestSpec).variable("number", 7);
            verify(requestSpec, never()).variable("number", 9);
        }
    }

    @Nested
    class ConversationComments {

        @Test
        void shouldPersistPullRequestConversationCommentsViaIssueCommentProcessor() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(issueCommentProcessor.process(any(), eq(PR_NUMBER), any(), any()))
                    .thenReturn(new IssueComment());

            GHIssueCommentConnection comments = createCommentConnection(
                    List.of(createGHComment(1001L, "first conversation comment"), createGHComment(1002L, "second")),
                    2,
                    false,
                    "cursor-end");
            stubSinglePrPage(createGHPullRequest(comments));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            // Routed through the same processor (and therefore the same issue_comment table) that issue
            // comments use, keyed by the PR's number.
            ArgumentCaptor<GitHubCommentDTO> captor = ArgumentCaptor.forClass(GitHubCommentDTO.class);
            verify(issueCommentProcessor, times(2))
                    .process(captor.capture(), eq(PR_NUMBER), any(ProcessingContext.class), any());
            assertThat(captor.getAllValues()).extracting(GitHubCommentDTO::id).containsExactly(1001L, 1002L);
            assertThat(captor.getAllValues())
                    .extracting(GitHubCommentDTO::body)
                    .containsExactly("first conversation comment", "second");
        }

        @Test
        void shouldCheckLaterPagesBeforeStoringAnEmbeddedCommand() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(pullRequestRepository.findByIdWithRepository(PR_ID)).thenReturn(Optional.of(entity));
            var pr = createGHPullRequest(
                    createCommentConnection(List.of(createGHComment(1001L, "/hephaestus review")), 2, true, "next"));
            String head = "b".repeat(40);
            pr.setHeadRefOid(head);
            stubSinglePrPage(pr);
            when(issueCommentSyncService.syncRemainingComments(eq(SCOPE_ID), eq(entity), eq("next"), eq(head), any()))
                    .thenReturn(SyncResult.completed(2));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            verify(issueCommentProcessor, never()).process(any(), anyInt(), any(), any());
            ArgumentCaptor<List<GitHubCommentDTO>> commands = ArgumentCaptor.captor();
            verify(issueCommentSyncService)
                    .syncRemainingComments(eq(SCOPE_ID), eq(entity), eq("next"), eq(head), commands.capture());
            assertThat(commands.getValue()).extracting(GitHubCommentDTO::id).containsExactly(1001L);
        }

        @Test
        void shouldFetchRemainingCommentsWhenPullRequestHasMoreThanEmbeddedPage() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(issueCommentProcessor.process(any(), eq(PR_NUMBER), any(), any()))
                    .thenReturn(new IssueComment());
            when(pullRequestRepository.findByIdWithRepository(PR_ID)).thenReturn(Optional.of(entity));

            GHIssueCommentConnection comments = createCommentConnection(
                    List.of(createGHComment(1001L, "embedded")),
                    25, // more than the embedded page of 10
                    true,
                    "cursor-page-1");
            stubSinglePrPage(createGHPullRequest(comments));
            when(issueCommentSyncService.syncRemainingComments(
                            eq(SCOPE_ID), eq(entity), eq("cursor-page-1"), any(), eq(List.of())))
                    .thenReturn(SyncResult.completed(24));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
            verify(pullRequestRepository).recordDiscussionRead(PR_ID, true);

            // The tail is drained from the embedded page's cursor, reusing the issue-comment sync service
            // rather than a parallel PR-only implementation.
            verify(issueCommentSyncService)
                    .syncRemainingComments(eq(SCOPE_ID), eq(entity), eq("cursor-page-1"), any(), eq(List.of()));
        }

        @Test
        void shouldReportARateLimitAndLeaveTheReadOpenWhenItEndsTheCommentPager() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(issueCommentProcessor.process(any(), eq(PR_NUMBER), any(), any()))
                    .thenReturn(new IssueComment());
            when(pullRequestRepository.findByIdWithRepository(PR_ID)).thenReturn(Optional.of(entity));
            stubSinglePrPage(createGHPullRequest(
                    createCommentConnection(List.of(createGHComment(1001L, "embedded")), 25, true, "cursor-page-1")));
            when(issueCommentSyncService.syncRemainingComments(
                            eq(SCOPE_ID), eq(entity), eq("cursor-page-1"), any(), eq(List.of())))
                    .thenReturn(SyncResult.abortedRateLimit(3));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_RATE_LIMIT);
            verify(pullRequestRepository).recordDiscussionRead(PR_ID, false);
            verify(pullRequestRepository, never()).recordDiscussionRead(PR_ID, true);
        }

        @Test
        void shouldReportAWarningWhenAProviderErrorEndsTheCommentPager() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(issueCommentProcessor.process(any(), eq(PR_NUMBER), any(), any()))
                    .thenReturn(new IssueComment());
            when(pullRequestRepository.findByIdWithRepository(PR_ID)).thenReturn(Optional.of(entity));
            stubSinglePrPage(createGHPullRequest(
                    createCommentConnection(List.of(createGHComment(1001L, "embedded")), 25, true, "cursor-page-1")));
            when(issueCommentSyncService.syncRemainingComments(
                            eq(SCOPE_ID), eq(entity), eq("cursor-page-1"), any(), eq(List.of())))
                    .thenReturn(SyncResult.completedWithWarnings(3));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
            verify(pullRequestRepository, never()).recordDiscussionRead(PR_ID, true);
        }

        @Test
        void shouldNotPaginateWhenEmbeddedCommentsAreComplete() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(issueCommentProcessor.process(any(), eq(PR_NUMBER), any(), any()))
                    .thenReturn(new IssueComment());

            GHIssueCommentConnection comments =
                    createCommentConnection(List.of(createGHComment(1001L, "only comment")), 1, false, "cursor-end");
            stubSinglePrPage(createGHPullRequest(comments));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            verify(issueCommentSyncService, never()).syncRemainingComments(any(), any(), any(), any(), any());
        }

        @Test
        void shouldSyncPullRequestWhenItHasNoConversationComments() {
            // A PR with no comments must not break the sync.
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            stubSinglePrPage(createGHPullRequest(createCommentConnection(List.of(), 0, false, null)));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            verify(issueCommentProcessor, never()).process(any(), anyInt(), any(), any());
            verify(issueCommentSyncService, never()).syncRemainingComments(any(), any(), any(), any(), any());
        }
    }
}
