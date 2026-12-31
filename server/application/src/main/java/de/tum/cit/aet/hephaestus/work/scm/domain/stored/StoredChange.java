package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.time.Instant;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/**
 * A pull request or a merge request.
 *
 * @param base the commit that the diff starts at
 * @param head the last commit
 * @param counts null when the tool did not give every count for this head
 * @param reviewDecision {@code APPROVED}, {@code CHANGES_REQUESTED} or {@code REVIEW_REQUIRED}
 * @param checks what a review reads about the checks of {@code head}, with the fields of {@code PullRequestChecksRecord};
 *     null without a head
 */
public record StoredChange(
        StoredWork work,
        @Nullable String base,
        @Nullable String head,
        @Nullable String targetBranch,
        @Nullable String sourceBranch,
        boolean draft,
        boolean merged,
        @Nullable Instant mergedAt,
        @Nullable User mergedBy,
        @Nullable Counts counts,
        @Nullable String reviewDecision,
        @Nullable ObjectNode checks,
        StoredDiscussion discussion) {
    public record Counts(int additions, int deletions, int changedFiles) {}
}
