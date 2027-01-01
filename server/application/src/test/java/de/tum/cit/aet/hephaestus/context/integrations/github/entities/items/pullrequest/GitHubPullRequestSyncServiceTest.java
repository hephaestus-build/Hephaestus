package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.CommentRead;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommitConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigInteger;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Limit;
import org.springframework.graphql.ResponseError;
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

    @Mock
    private GitHubContent content;

    private GitHubPullRequestSyncService service;
    private GitHubReads reads;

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

        reads = spy(GitHubRepositoryPagesFixture.reads(content));
        service = new GitHubPullRequestSyncService(
                repositoryRepository,
                pullRequestRepository,
                graphQlClientProvider,
                pullRequestProcessor,
                mock(GitHubTimelineRecorder.class),
                new GitHubClosingIssueClient(reads),
                new GitHubPullRequestPages(
                        pullRequestProcessor,
                        mock(GitHubTimelineRecorder.class),
                        new GitHubClosingIssueClient(reads),
                        issueCommentProcessor,
                        issueCommentSyncService,
                        mock(GitHubPullRequestReviewProcessor.class),
                        reviewSyncService,
                        reviewCommentSyncService,
                        pullRequestRepository,
                        SourceWritesFixture.over(transactionTemplate),
                        exceptionClassifier),
                SourceWritesFixture.over(transactionTemplate),
                syncProperties,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                exceptionClassifier,
                graphQlSyncHelper,
                reads);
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

    private GHPullRequestConnection stubSinglePrPage(GHPullRequest prNode, ResponseError... errors) {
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
        when(response.getErrors()).thenReturn(List.of(errors));
        ClientResponseField field = mock(ClientResponseField.class);
        when(response.field("repository.pullRequests")).thenReturn(field);
        when(field.toEntity(GHPullRequestConnection.class)).thenReturn(connection);
        when(requestSpec.execute()).thenReturn(Mono.just(response));

        when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(createRepository()));
        return connection;
    }

    @Test
    void shouldKeepTheCommitCountWhenTheListCannotReadTheRollup() {
        var pull = createGHPullRequest(createCommentConnection(List.of(), 0, false, null));
        var commit = new GHCommit();
        commit.setOid("b".repeat(40));
        var node = new GHPullRequestCommit();
        node.setCommit(commit);
        var commits = new GHPullRequestCommitConnection();
        commits.setNodes(List.of(node));
        commits.setTotalCount(4);
        pull.setCommits(commits);
        var error = mock(ResponseError.class);
        when(error.getPath())
                .thenReturn("repository.pullRequests.nodes[0].commits.nodes[0].commit.statusCheckRollup.state");
        stubSinglePrPage(pull, error);
        when(pullRequestProcessor.process(any(), any())).thenReturn(createPullRequest());

        service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

        var dto = ArgumentCaptor.forClass(GitHubPullRequestDTO.class);
        verify(pullRequestProcessor).process(dto.capture(), any());
        assertThat(dto.getValue().headChecks()).isNull();
        assertThat(dto.getValue().commits()).isEqualTo(4);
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

    private GitHubContent.Arguments single(int number) {
        return new GitHubContent.Arguments(
                Map.of("owner", "test-org", "name", "test-repo"),
                Map.of("number", number),
                null,
                GitHubContent.Timeout.EXTENDED);
    }

    @Nested
    class SinglePullRequestRefresh {
        private static final String PULL = """
                {"repository":{"pullRequest":{"id":"PR_1","number":42,"fullDatabaseId":"999","title":"Test PR",
                "state":"OPEN","closingIssuesReferences":{"nodes":[{"number":1}],
                "pageInfo":{"hasNextPage":true,"endCursor":"tail"}}}}}
                """;
        private static final String TAIL = """
                {"node":{"closingIssuesReferences":{"nodes":[{"number":2}],"pageInfo":{"hasNextPage":false}}}}
                """;

        @Test
        void shouldReadOnePullRequestAgainAndProcessItWithTheSyncContext() {
            var grant = GitHubRepositoryPagesFixture.grant(SCOPE_ID);
            var tail = new GitHubContent.Arguments(
                    Map.of("id", "PR_1", "after", "tail"), Map.of(), null, GitHubContent.Timeout.EXTENDED);
            var waiter = GitHubContent.Waiter.INBOX;
            var gap = new GitHubContent.Gap("repository.pullRequest.assignees", GitHubContent.Failure.FORBIDDEN);
            when(content.read(grant, "GetPullRequestByNumber", single(PR_NUMBER), waiter))
                    .thenReturn(new GitHubContent.Data(PULL, List.of(gap)));
            when(content.read(grant, "GetPullRequestClosingIssues", tail, waiter))
                    .thenReturn(new GitHubContent.Data(TAIL, List.of()));
            Repository repository = createRepository();
            when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(repository));
            when(pullRequestProcessor.process(any(), any())).thenReturn(createPullRequest());

            assertThat(service.refreshPullRequest(SCOPE_ID, repository, PR_NUMBER, EventSteps.untracked()))
                    .isTrue();

            verify(content).read(grant, "GetPullRequestByNumber", single(PR_NUMBER), waiter);
            verify(content).read(grant, "GetPullRequestClosingIssues", tail, waiter);
            ArgumentCaptor<GitHubPullRequestDTO> captor = ArgumentCaptor.forClass(GitHubPullRequestDTO.class);
            verify(pullRequestProcessor).process(captor.capture(), any(ProcessingContext.class));
            assertThat(captor.getValue().number()).isEqualTo(PR_NUMBER);
            assertThat(captor.getValue().closingIssueNumbers()).containsExactly(1, 2);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldKeepStoredLinksWhenAClosingReferenceIsUnreadable(boolean embedded) {
            var path = embedded ? "repository.pullRequest" : "node";
            var gap = new GitHubContent.Gap(
                    path + ".closingIssuesReferences.nodes[0].number", GitHubContent.Failure.FORBIDDEN);
            when(content.read(any(), eq("GetPullRequestByNumber"), any(), any()))
                    .thenReturn(new GitHubContent.Data(PULL, embedded ? List.of(gap) : List.of()));
            if (!embedded)
                when(content.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                        .thenReturn(new GitHubContent.Data(TAIL, List.of(gap)));

            when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(createRepository()));
            when(pullRequestProcessor.process(any(), any())).thenReturn(createPullRequest());

            assertThat(service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked()))
                    .isTrue();
            verify(content, times(embedded ? 1 : 2)).read(any(), any(), any(), any());
            var dto = ArgumentCaptor.forClass(GitHubPullRequestDTO.class);
            verify(pullRequestProcessor).process(dto.capture(), any(ProcessingContext.class));
            assertThat(dto.getValue().closingIssueNumbers()).isNull();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldStopTheRefreshWhenTheClosingListHasAnErrorOrNoEndFlag(boolean fieldError) {
            var gap = new GitHubContent.Gap(
                    "repository.pullRequest.closingIssuesReferences", GitHubContent.Failure.FORBIDDEN);
            var data = fieldError ? PULL : PULL.replace("\"hasNextPage\":true,", "");
            when(content.read(any(), eq("GetPullRequestByNumber"), any(), any()))
                    .thenReturn(new GitHubContent.Data(data, fieldError ? List.of(gap) : List.of()));

            assertThat(service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked()))
                    .isFalse();
            verify(content).read(any(), any(), any(), any());
            verify(pullRequestProcessor, never()).process(any(), any());
        }

        @Test
        void shouldReturnTheWriteFailureToTheInbox() {
            var failure = new DataAccessResourceFailureException("Write unavailable");
            when(content.read(any(), any(), any(), any()))
                    .thenReturn(new GitHubContent.Data(PULL, List.of()), new GitHubContent.Data(TAIL, List.of()));
            when(repositoryRepository.findById(REPO_ID)).thenReturn(Optional.of(createRepository()));
            when(pullRequestProcessor.process(any(), any())).thenThrow(failure);

            assertThatThrownBy(() ->
                            service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked()))
                    .isSameAs(failure);
        }

        @Test
        void shouldLetTheInboxRetryWhenFindingTheGrantFails() {
            var failure = new DataAccessResourceFailureException("Grant unavailable");
            doThrow(failure).when(reads).find(SCOPE_ID);
            assertThatThrownBy(() ->
                            service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked()))
                    .isSameAs(failure);
            verify(content, never()).read(any(), any(), any(), any());
        }

        @ParameterizedTest
        @ValueSource(strings = {"missing", "refused", "outage"})
        void shouldLeaveTheWebhookViewStandingWhenTheRefreshFails(String reason) {
            GitHubContent.Reason failure = switch (reason) {
                case "missing" -> new GitHubContent.Missing(7L);
                case "refused" -> new GitHubContent.Refused(7L);
                default -> GitHubContent.Failure.UNAVAILABLE;
            };
            when(content.read(any(), eq("GetPullRequestByNumber"), any(), eq(GitHubContent.Waiter.INBOX)))
                    .thenReturn(new GitHubContent.Failed(failure));

            assertThat(service.refreshPullRequest(SCOPE_ID, createRepository(), PR_NUMBER, EventSteps.untracked()))
                    .isFalse();
            verify(pullRequestProcessor, never()).process(any(), any());
        }
    }

    @Nested
    class UnknownCounts {
        @BeforeEach
        void twoPullRequestsHaveUnknownCounts() {
            when(pullRequestRepository.findNumbersToReread(eq(SCOPE_ID), eq(REPO_ID), any(), eq(Limit.of(20))))
                    .thenReturn(List.of(7, 9));
        }

        private void failRead(GitHubContent.Reason reason) {
            when(content.read(any(), eq("GetPullRequestByNumber"), any(), eq(GitHubContent.Waiter.SYNC)))
                    .thenReturn(new GitHubContent.Failed(reason));
        }

        @Test
        void shouldStopBeforeTheNextPullRequestWhenTheInstallationGetsNoToken() {
            failRead(new GitHubContent.Refused(7L));

            assertThatThrownBy(() -> service.rereadPullRequests(SCOPE_ID, createRepository()))
                    .isInstanceOfSatisfying(
                            InstallationRefusedException.class,
                            failure -> assertThat(failure.getInstallationId()).isEqualTo(7L));
            verify(content).read(any(), any(), eq(single(7)), eq(GitHubContent.Waiter.SYNC));
            verify(content, never()).read(any(), any(), eq(single(9)), any());
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldReadEachListedPullRequestByNumberAlsoAfterOneFailed(boolean gone) {
            failRead(gone ? GitHubContent.Failure.NOT_FOUND : GitHubContent.Failure.UNAVAILABLE);

            service.rereadPullRequests(SCOPE_ID, createRepository());

            verify(content).read(any(), any(), eq(single(7)), eq(GitHubContent.Waiter.SYNC));
            verify(content).read(any(), any(), eq(single(9)), eq(GitHubContent.Waiter.SYNC));
        }

        @Test
        void shouldStopWhenTheRateLimitIsCritical() {
            failRead(GitHubContent.Failure.UNAVAILABLE);
            when(graphQlClientProvider.isRateLimitCritical(SCOPE_ID)).thenReturn(false, true);

            service.rereadPullRequests(SCOPE_ID, createRepository());

            verify(content).read(any(), any(), eq(single(7)), eq(GitHubContent.Waiter.SYNC));
            verify(content, never()).read(any(), any(), eq(single(9)), any());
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
        void shouldStoreAnEmbeddedCommandWithItsOwnHead() {
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            when(pullRequestRepository.findByIdWithRepository(PR_ID)).thenReturn(Optional.of(entity));
            var pr = createGHPullRequest(
                    createCommentConnection(List.of(createGHComment(1001L, "/hephaestus review")), 2, true, "next"));
            String head = "b".repeat(40);
            pr.setHeadRefOid(head);
            stubSinglePrPage(pr);
            when(issueCommentSyncService.syncRemainingComments(SCOPE_ID, entity, "next", true))
                    .thenReturn(SyncResult.completed(1));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            verify(issueCommentProcessor).process(any(), eq(PR_NUMBER), any(), eq(new CommentRead(head, true, 1L)));
            verify(issueCommentSyncService).syncRemainingComments(SCOPE_ID, entity, "next", true);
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
            when(issueCommentSyncService.syncRemainingComments(SCOPE_ID, entity, "cursor-page-1", true))
                    .thenReturn(SyncResult.completed(24));
            when(pullRequestRepository.startDiscussionPages(PR_ID)).thenReturn(Optional.of("before"));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
            verify(pullRequestRepository).completeDiscussionRead(PR_ID, "before");

            // The tail is drained from the embedded page's cursor, reusing the issue-comment sync service
            // rather than a parallel PR-only implementation.
            verify(issueCommentSyncService).syncRemainingComments(SCOPE_ID, entity, "cursor-page-1", true);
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
            when(issueCommentSyncService.syncRemainingComments(SCOPE_ID, entity, "cursor-page-1", true))
                    .thenReturn(SyncResult.abortedRateLimit(3));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_RATE_LIMIT);
            verify(pullRequestRepository).startDiscussionPages(PR_ID);
            verify(pullRequestRepository, never()).completeDiscussionRead(eq(PR_ID), anyString());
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
            when(issueCommentSyncService.syncRemainingComments(SCOPE_ID, entity, "cursor-page-1", true))
                    .thenReturn(SyncResult.completedWithWarnings(3));

            SyncResult result =
                    service.syncForRepository(SCOPE_ID, REPO_ID, null, null).result();

            assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
            verify(pullRequestRepository, never()).completeDiscussionRead(eq(PR_ID), anyString());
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

            verify(issueCommentSyncService, never()).syncRemainingComments(any(), any(), any(), anyBoolean());
        }

        @Test
        void shouldSyncPullRequestWhenItHasNoConversationComments() {
            // A PR with no comments must not break the sync.
            PullRequest entity = createPullRequest();
            when(pullRequestProcessor.process(any(), any())).thenReturn(entity);
            stubSinglePrPage(createGHPullRequest(createCommentConnection(List.of(), 0, false, null)));

            service.syncForRepository(SCOPE_ID, REPO_ID, null, null);

            verify(issueCommentProcessor, never()).process(any(), anyInt(), any(), any());
            verify(issueCommentSyncService, never()).syncRemainingComments(any(), any(), any(), anyBoolean());
        }
    }
}
