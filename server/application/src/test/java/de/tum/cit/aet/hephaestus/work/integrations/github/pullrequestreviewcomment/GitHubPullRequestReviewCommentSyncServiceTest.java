package de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentConnection;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPullRequestReviewCommentState;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubReviewThreadDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.math.BigInteger;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubPullRequestReviewCommentSyncServiceTest extends BaseUnitTest {

    private static final long ROOT_COMMENT_ID = 2494208170L;
    private static final long PROVIDER_ID = 7L;
    private static final long THREAD_ID = 11L;
    private static final long RESOLVER_ID = 6188L;

    private final PullRequestReviewThreadRepository threads = mock(PullRequestReviewThreadRepository.class);
    private final GitHubPullRequestReviewCommentProcessor comments =
            mock(GitHubPullRequestReviewCommentProcessor.class);
    private final GitHubUserProcessor users = mock(GitHubUserProcessor.class);
    private final GitHubPullRequestReviewCommentSyncService service = new GitHubPullRequestReviewCommentSyncService(
            threads,
            mock(GitHubGraphQlClientProvider.class),
            comments,
            users,
            mock(GitHubSyncProperties.class),
            mock(GitHubExceptionClassifier.class),
            mock(GitHubGraphQlSyncCoordinator.class),
            SourceWritesFixture.over(mock(TransactionTemplate.class)));

    @Test
    void shouldWaitForSubmissionBeforeStoringAThreadAndItsComments() {
        var dto = read("PRRT_new", false);
        var nodes = Objects.requireNonNull(dto.commentsConnection());
        var root = nodes.getNodes().getFirst();
        root.setState(GHPullRequestReviewCommentState.PENDING);
        var unknown = new GHPullRequestReviewComment();
        unknown.setFullDatabaseId(BigInteger.TEN);
        nodes.setNodes(List.of(root, unknown));
        var request = pullRequest();
        var result = service.processThread(dto, request, 1L, SyncResult.Status.COMPLETED_WITH_WARNINGS);
        assertThat(result.comments()).isZero();
        assertThat(result.read()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        verifyNoInteractions(threads, comments, users);

        root.setState(GHPullRequestReviewCommentState.SUBMITTED);
        var stored = storedThread(null);
        var saved = new PullRequestReviewComment();
        saved.setThread(stored);
        when(comments.processCreated(any(), eq(request), eq(stored), any())).thenReturn(saved);
        assertThat(service.processThread(dto, request, 1L, SyncResult.Status.COMPLETED)
                        .comments())
                .isOne();
        verify(comments).processCreated(any(), eq(request), eq(stored), any());
        verify(threads).completeRootComment(THREAD_ID, saved);
    }

    @Test
    void shouldRecordTheNodeIdWhenTheWebhookStoredTheThreadWithoutOne() {
        // The review-comment webhook stores a thread under its root comment's id, with no node id and unresolved.
        var stored = storedThread(null);
        var root = new PullRequestReviewComment();
        root.setThread(stored);
        when(comments.processCreated(any(), any(PullRequest.class), any(PullRequestReviewThread.class), any()))
                .thenReturn(root);

        service.processThread(read("PRRT_kwDOQNWqEc5hJ2Ab", true), pullRequest(), 1L, SyncResult.Status.COMPLETED);

        // Only the node id and root comment columns are written; the loaded row, read without a lock, is never saved
        // back, so a resolve that a webhook commits meanwhile stays as written.
        verify(threads).completeNodeId(THREAD_ID, "PRRT_kwDOQNWqEc5hJ2Ab");
        verify(threads).completeRootComment(THREAD_ID, root);
        verify(threads, never()).save(any());
        assertThat(stored.getState()).isEqualTo(PullRequestReviewThread.State.UNRESOLVED);
    }

    @Test
    void shouldKeepTheStoredNodeIdWhenTheReadNamesAnother() {
        var stored = storedThread("PRRT_stored");

        service.processThread(read("PRRT_other", false), pullRequest(), 1L, SyncResult.Status.COMPLETED);

        assertThat(stored.getNodeId()).isEqualTo("PRRT_stored");
        verify(threads, never()).completeNodeId(anyLong(), any());
        verify(threads, never()).save(any());
    }

    /** The REST and GraphQL thread reads share the resolver check. */
    @Test
    void shouldStoreNoErasedResolverOnANewThread() {
        var resolver = new GitHubUserDTO(
                RESOLVER_ID, RESOLVER_ID, "resolver", null, "https://github.com/resolver", null, null);
        when(users.erased(PROVIDER_ID, RESOLVER_ID)).thenReturn(true);
        when(threads.save(any())).thenAnswer(call -> call.getArgument(0));

        service.processThread(read("PRRT_new", true, resolver), pullRequest(), 1L, SyncResult.Status.COMPLETED);

        var saved = ArgumentCaptor.forClass(PullRequestReviewThread.class);
        verify(threads).save(saved.capture());
        assertThat(saved.getValue().getState()).isEqualTo(PullRequestReviewThread.State.RESOLVED);
        assertThat(saved.getValue().getResolvedBy())
                .as("an erased person resolves as nobody")
                .isNull();
        verify(users, never()).ensureExists(any(), any());
    }

    private PullRequestReviewThread storedThread(@Nullable String nodeId) {
        var thread = new PullRequestReviewThread();
        thread.setId(THREAD_ID);
        thread.setNativeId(ROOT_COMMENT_ID);
        if (nodeId != null) thread.setNodeId(nodeId);
        thread.setState(PullRequestReviewThread.State.UNRESOLVED);
        when(threads.findNativeIdByNodeOrComments(
                        eq(PROVIDER_ID), eq(5L), any(), eq(List.of(ROOT_COMMENT_ID)), eq(ROOT_COMMENT_ID)))
                .thenReturn(Optional.of(ROOT_COMMENT_ID));
        when(threads.findByNativeIdAndProviderId(ROOT_COMMENT_ID, PROVIDER_ID)).thenReturn(Optional.of(thread));
        return thread;
    }

    private static PullRequest pullRequest() {
        var provider = new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com");
        provider.setId(PROVIDER_ID);
        var repository = new Repository();
        repository.setId(3L);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        var pullRequest = new PullRequest();
        pullRequest.setId(5L);
        pullRequest.setRepository(repository);
        pullRequest.setNumber(1);
        return pullRequest;
    }

    private static GitHubReviewThreadDTO read(String nodeId, boolean resolved) {
        return read(nodeId, resolved, null);
    }

    private static GitHubReviewThreadDTO read(String nodeId, boolean resolved, @Nullable GitHubUserDTO resolvedBy) {
        var comment = new GHPullRequestReviewComment();
        comment.setState(GHPullRequestReviewCommentState.SUBMITTED);
        comment.setId("PRRC_root");
        comment.setFullDatabaseId(BigInteger.valueOf(ROOT_COMMENT_ID));
        var comments = new GHPullRequestReviewCommentConnection();
        comments.setNodes(List.of(comment));
        return new GitHubReviewThreadDTO(
                nodeId, "README.md", 1, null, "RIGHT", null, resolved, false, false, resolvedBy, comments);
    }
}
