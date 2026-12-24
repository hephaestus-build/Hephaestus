package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemQueryRepository.StandingReview;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer.ReviewState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Where each reviewer of one pull request stands. */
final class ReviewerStandings {

    /**
     * Comments precede verdicts. An undated standing GitLab approval is the current approvedBy state,
     * so it takes precedence over dated history; the provider's stated reviewer state still wins.
     */
    private static final Comparator<StandingReview> STANDING = Comparator.comparing(
                    (StandingReview review) -> review.getState() != PullRequestReview.State.COMMENTED)
            .thenComparing(StandingReview::getSubmittedAt, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(StandingReview::getId);

    private static final Comparator<ReviewerDTO> LISTED = Comparator.comparing(ReviewerDTO::state)
            .thenComparing(reviewer -> reviewer.user().name(), ActivityScopeResolver.NAMES)
            .thenComparing(reviewer -> reviewer.user().login(), ActivityScopeResolver.NAMES);

    private ReviewerStandings() {}

    /**
     * The reviewers besides the author, listed by {@link ReviewerState}, then by name.
     *
     * <ul>
     *   <li>GitHub lists only the reviewers it is waiting for, so a listed reviewer is REQUESTED.
     *   <li>GitLab keeps every reviewer listed and says where each review stands; asking a reviewer again sets
     *       them back to unreviewed, so that state is the reviewer's. Where GitLab stated none, a standing review
     *       is taken over the request.
     *   <li>Anyone else reviewing stands where their latest verdict left them, or their latest comment when they
     *       gave no verdict.
     * </ul>
     *
     * @param keepsReviewersListed whether the provider keeps a reviewer listed after they reviewed, as GitLab does
     */
    static List<ReviewerDTO> of(
            @Nullable User author,
            List<StandingReview> reviews,
            List<ReviewRequest> requests,
            boolean keepsReviewersListed) {
        Map<Long, ReviewerDTO> byUser = new HashMap<>();
        reviews.stream()
                .sorted(STANDING)
                .forEach(review -> byUser.put(
                        review.getReviewer().getId(), reviewer(review.getReviewer(), state(review.getState()))));
        for (ReviewRequest request : requests) {
            User user = request.getReviewer();
            ReviewState stated = request.getReviewState();
            if (stated != null) {
                byUser.put(user.getId(), reviewer(user, state(stated)));
            } else if (!keepsReviewersListed || !byUser.containsKey(user.getId())) {
                byUser.put(user.getId(), reviewer(user, ReviewerState.REQUESTED));
            }
        }
        if (author != null) {
            byUser.remove(author.getId());
        }
        return byUser.values().stream().sorted(LISTED).toList();
    }

    private static ReviewerDTO reviewer(User user, ReviewerState state) {
        return new ReviewerDTO(Objects.requireNonNull(UserInfoDTO.fromUser(user)), state);
    }

    /** Where GitLab says a reviewer stands: not begun, begun but not submitted, or withdrawn is still requested. */
    private static ReviewerState state(ReviewState stated) {
        return switch (stated) {
            case UNREVIEWED, REVIEW_STARTED, UNAPPROVED -> ReviewerState.REQUESTED;
            case REVIEWED -> ReviewerState.COMMENTED;
            case APPROVED -> ReviewerState.APPROVED;
            case REQUESTED_CHANGES -> ReviewerState.CHANGES_REQUESTED;
        };
    }

    private static ReviewerState state(PullRequestReview.State verdict) {
        return switch (verdict) {
            case APPROVED -> ReviewerState.APPROVED;
            case CHANGES_REQUESTED -> ReviewerState.CHANGES_REQUESTED;
            default -> ReviewerState.COMMENTED;
        };
    }
}
