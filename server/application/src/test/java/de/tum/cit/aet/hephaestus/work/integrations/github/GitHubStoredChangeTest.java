package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import org.junit.jupiter.api.Test;

class GitHubStoredChangeTest extends BaseUnitTest {
    @Test
    void keepsTheRangeAtTheReviewedRevisionAfterALineMoves() {
        var comment = new PullRequestReviewComment();
        comment.setNativeId(1L);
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
        assertThat(GitHubStoredChange.lineComment(comment).position())
                .isEqualTo(new ChangeDiscussion.Position(
                        "src/Example.java",
                        "b".repeat(40),
                        9,
                        12,
                        ChangeDiscussion.Side.LEFT,
                        ChangeDiscussion.Side.RIGHT));
        comment.setOriginalLine(0);
        assertThat(GitHubStoredChange.lineComment(comment).position()).isNull();
        comment.setOriginalLine(8);
        assertThat(GitHubStoredChange.lineComment(comment).position()).isNull();
    }
}
