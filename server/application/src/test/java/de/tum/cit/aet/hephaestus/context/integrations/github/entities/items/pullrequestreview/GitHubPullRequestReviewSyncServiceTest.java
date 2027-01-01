package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Data;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class GitHubPullRequestReviewSyncServiceTest extends BaseUnitTest {
    private static final long SCOPE = 100L;

    private final GitHubContent content = mock(GitHubContent.class);
    private final GitHubPullRequestReviewProcessor processor = mock(GitHubPullRequestReviewProcessor.class);
    private final GitHubPullRequestReviewSyncService service = new GitHubPullRequestReviewSyncService(
            processor,
            mock(GitHubExceptionClassifier.class),
            SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
            GitHubRepositoryPagesFixture.reads(content));

    /** One review on the page has more comments than its first page, and the read of the rest fails. */
    @Test
    void shouldNotReportTheReviewsReadWholeWhenAReviewsCommentsWereNotAllRead() {
        answer("GetPullRequestReviews", reviews(true));
        answer("GetReviewComments", new Failed(Failure.UNAVAILABLE));

        SyncResult result = service.syncRemainingReviews(SCOPE, pullRequest(), "after-first-page");

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
    }

    @Test
    void shouldRepeatOnlyTheWriteOfAPageWhenAnotherTransactionHoldsTheLock() {
        answer("GetPullRequestReviews", reviews(false));
        when(processor.process(any(), eq(500L), any()))
                .thenThrow(new CannotAcquireLockException("Concurrent write"))
                .thenReturn(new PullRequestReview());

        SyncResult result = service.syncRemainingReviews(SCOPE, pullRequest(), "after-first-page");

        assertThat(result).isEqualTo(SyncResult.completed(1));
        verify(content).read(any(), eq("GetPullRequestReviews"), any(), any());
    }

    @Test
    void shouldStopReviewPagingWithoutDeletingDataWhenGitHubReportsANativeMissingParent() {
        answer("GetPullRequestReviews", new Failed(Failure.NOT_FOUND, "repository.pullRequest"));

        var result = service.syncRemainingReviews(SCOPE, pullRequest(), "after-first-page");

        assertThat(result).isEqualTo(SyncResult.completedWithWarnings(0));
        verifyNoInteractions(processor);
    }

    private void answer(String document, GitHubContent.Answer answer) {
        when(content.read(any(), eq(document), any(), any())).thenReturn(answer);
    }

    private static Data reviews(boolean moreComments) {
        return new Data("""
                {"repository":{"pullRequest":{"reviews":{"nodes":[{"id":"R_1","comments":{"nodes":[],"totalCount":2,
                "pageInfo":{"hasNextPage":%b,"endCursor":"after-first-comment"}}}],"totalCount":1,
                "pageInfo":{"hasNextPage":false}}}}}
                """.formatted(moreComments), List.of());
    }

    private static PullRequest pullRequest() {
        var repository = new Repository();
        repository.setNameWithOwner("owner/repo");
        var pr = new PullRequest();
        pr.setId(500L);
        pr.setNumber(42);
        pr.setRepository(repository);
        return pr;
    }
}
