package de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview;

import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongPredicate;

/**
 * Whose review a stored row is. GitLab's derived review keys can collide. Only the stored author can attribute a
 * review to a person.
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

    /** Whether the provider stopped listing an approval whose author is still eligible for sync. */
    public static boolean withdrawnFrom(PullRequestReview review, Set<Long> listedApprovers, LongPredicate erased) {
        User author = review.getAuthor();
        if (author == null) return false;
        long nativeId = author.getNativeId();
        return !listedApprovers.contains(nativeId) && !erased.test(nativeId);
    }
}
