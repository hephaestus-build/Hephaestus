package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredLineComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitHubStoredDiscussionsTest extends BaseUnitTest {
    @Test
    void keepsTheRangeAtTheReviewedRevisionAfterALineMoves() {
        var comment = new PullRequestReviewComment();
        comment.setId(1L);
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
        var stored = GitHubStoredDiscussions.stored(comment);
        assertThat(stored.commit()).isEqualTo("b".repeat(40));
        assertThat(stored.position())
                .isEqualTo(new StoredLineComment.Position(
                        9, 12, StoredLineComment.Side.LEFT, StoredLineComment.Side.RIGHT));
        comment.setOriginalLine(0);
        assertThat(GitHubStoredDiscussions.stored(comment).position()).isNull();
        comment.setOriginalLine(8);
        assertThat(GitHubStoredDiscussions.stored(comment).position()).isNull();
    }
}
