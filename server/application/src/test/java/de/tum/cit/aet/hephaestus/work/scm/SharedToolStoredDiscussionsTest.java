package de.tum.cit.aet.hephaestus.work.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment.Position;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredLineComment.Side;
import java.util.List;
import org.junit.jupiter.api.Test;

class SharedToolStoredDiscussionsTest extends BaseUnitTest {
    @Test
    void keepsTheRangeAtTheReviewedRevisionAfterALineMoves() {
        var comment = new PullRequestReviewComment();
        comment.setPath("src/Example.java");
        comment.setCommitId("a".repeat(40));
        comment.setLine(45);
        comment.setStartLine(41);
        comment.setOriginalCommitId("b".repeat(40));
        comment.setOriginalStartLine(9);
        comment.setOriginalLine(12);
        comment.setStartSide(PullRequestReviewComment.Side.LEFT);
        comment.setSide(PullRequestReviewComment.Side.RIGHT);
        comment.setOutdated(true);
        var pullRequests = mock(PullRequestRepository.class);
        SharedStoredWorkFixtures.holds(pullRequests, 3, new PullRequest());
        var comments = mock(PullRequestReviewCommentRepository.class);
        when(comments.findRecentWithContextByPullRequestId(eq(3L), eq("GITHUB"), any()))
                .thenReturn(SharedStoredWorkFixtures.complete(List.of(comment)));
        var stored = SharedStoredWorkFixtures.over(pullRequests, comments);

        assertThat(stored.lineComments(3, 1)).singleElement().satisfies(read -> {
            assertThat(read.commit()).isEqualTo("b".repeat(40));
            assertThat(read.position()).isEqualTo(new Position(9, 12, Side.LEFT, Side.RIGHT));
        });
        comment.setOriginalLine(0);
        assertThat(stored.lineComments(3, 1).getFirst().position()).isNull();
        comment.setOriginalLine(8);
        assertThat(stored.lineComments(3, 1).getFirst().position()).isNull();
    }
}
