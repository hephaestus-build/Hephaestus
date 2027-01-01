package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A pull request or a merge request.
 *
 * @param base the commit that the diff starts at
 * @param head the last commit
 * @param counts null when the tool did not give every count for this head
 * @param reviewDecision {@code APPROVED}, {@code CHANGES_REQUESTED} or {@code REVIEW_REQUIRED}
 * @param closingIssues how many issues the tool lists that this change closes, also those that are not stored. Null if
 *     nobody read that list to its end for the content of now
 * @param checks what a review reads about checks, with the fields of {@code PullRequestChecksRecord}: one record for
 *     {@code head}, and one for an earlier commit whose checks the tool still has. A review can be about that one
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
        @Nullable ProviderUser mergedBy,
        @Nullable Counts counts,
        @Nullable String reviewDecision,
        @Nullable Integer closingIssues,
        List<ObjectNode> checks) {
    public record Counts(int additions, int deletions, int changedFiles) {}

    /** Names only the commit when nothing is known about its checks. */
    public ObjectNode checksOf(String commit) {
        return checks.stream()
                .filter(record -> commit.equals(record.path("commit_sha").asString("")))
                .findFirst()
                .orElseGet(() -> JsonNodeFactory.instance.objectNode().put("commit_sha", commit));
    }
}
