package de.tum.cit.aet.hephaestus.work.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import org.junit.jupiter.api.Test;

class ChangeDiscussionTest extends BaseUnitTest {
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
        assertThat(ChangeDiscussion.position(comment, IntegrationKind.GITHUB))
                .isEqualTo(new ChangeDiscussion.Position(
                        "src/Example.java",
                        "b".repeat(40),
                        9,
                        12,
                        PullRequestReviewComment.Side.LEFT,
                        PullRequestReviewComment.Side.RIGHT));
        comment.setOriginalLine(0);
        assertThat(ChangeDiscussion.position(comment, IntegrationKind.GITHUB)).isNull();
        comment.setOriginalLine(8);
        assertThat(ChangeDiscussion.position(comment, IntegrationKind.GITHUB)).isNull();
    }
}
