package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview;

import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import java.util.Objects;
import java.util.Set;

/**
 * Whose review a stored review row is. A GitLab review's key derives from its reviewer's GitLab user ID and truncates
 * it, and a GitLab review without an author belongs to an erased reviewer. So a row found under a derived key is a
 * person's review only when its stored author is that person (#6209).
 */
public final class ReviewAttribution {
    private ReviewAttribution() {}

    /** Whether {@code review} is {@code approver}'s approval, not a row that only shares its key. */
    public static boolean approvedBy(PullRequestReview review, User approver) {
        User author = review.getAuthor();
        return author != null && Objects.equals(author.getNativeId(), approver.getNativeId());
    }

    /** Whether {@code review} is {@code author}'s review of {@code pr} in {@code state}. */
    public static boolean reviewOf(
            PullRequestReview review, User author, PullRequest pr, PullRequestReview.State state) {
        User stored = review.getAuthor();
        PullRequest parent = review.getPullRequest();
        return stored != null
                && Objects.equals(stored.getNativeId(), author.getNativeId())
                && parent != null
                && Objects.equals(parent.getId(), pr.getId())
                && review.getState() == state;
    }

    /**
     * Whether {@code review} is an attributed approval whose approver the provider no longer lists. A review without
     * an author is no one's approval, so it is never withdrawn on anyone's behalf.
     */
    public static boolean withdrawnFrom(PullRequestReview review, Set<Long> listedApprovers) {
        User author = review.getAuthor();
        return author != null && !listedApprovers.contains(author.getNativeId());
    }
}
