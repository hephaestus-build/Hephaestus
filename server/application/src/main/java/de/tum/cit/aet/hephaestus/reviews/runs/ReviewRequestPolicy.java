package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.requests.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewRequestPolicy {
    private final ReviewRepository reviews;
    private final PracticeReviewProperties properties;
    private final MembershipReviewSelection selection;
    private final Clock clock;
    private final ReviewGate gate;

    /**
     * Why a member's request for a review of the item is refused, if it is. The review request asks before its pin and
     * again under the workspace lock, so no other request of the workspace changes the counts until its review is
     * recorded.
     *
     * @param question whether the request asks a question, so it is no repeat of the last request and skips the cooldown
     */
    public Optional<ReviewRequestReason> refusal(
            ReviewWorkspace workspace, long itemId, long accountId, boolean question) {
        long workspaceId = workspace.id();
        var refusal = gate.refusal(workspace, ReviewOrigin.REQUEST);
        if (refusal.isPresent()) return Optional.of(refusal.orElseThrow().eventReason());
        var person = List.of(accountId);
        if (selection.eligibleAccountIds(workspaceId, person).isEmpty())
            return Optional.of(personRefusal(workspaceId, person, accountId));
        var now = clock.instant();
        if (quotaExhausted(workspaceId, accountId)) return Optional.of(ReviewRequestReason.REQUESTER_QUOTA_EXHAUSTED);
        if (!question && reviews.existsRequestSince(workspaceId, itemId, now.minus(Duration.ofMinutes(15))))
            return Optional.of(ReviewRequestReason.REQUEST_COOLDOWN_ACTIVE);
        // A trial on the same work holds nothing that the developer's own request would.
        if (reviews.existsByWorkspaceIdAndItemIdAndStatusInAndKindNot(
                workspaceId, itemId, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING), ReviewKind.TRIAL))
            return Optional.of(ReviewRequestReason.CONCURRENT_DUPLICATE);
        return Optional.empty();
    }

    /** The link comes first, so a person without one gets the same answer whatever they chose about AI. */
    private ReviewRequestReason personRefusal(long workspaceId, List<Long> person, long accountId) {
        if (selection.unlinked(workspaceId, accountId)) return ReviewRequestReason.REQUESTER_UNLINKED;
        return selection.selectableAccountIds(workspaceId, person).isEmpty()
                ? ReviewRequestReason.OUT_OF_REVIEW_SCOPE
                : ReviewRequestReason.MEMBER_AI_DECLINED;
    }

    /**
     * Whether the member asked for as many reviews in the last hour as one person may. It is the only part of the policy
     * that a review of a board keeps: a board reaches AI by the board review switch, not the member's choice (ADR 0165), and one
     * review of each version replaces the cooldown and the duplicate check. All requests of the member count
     * together.
     */
    public boolean quotaExhausted(long workspaceId, long accountId) {
        int quota = properties.maxRequestsPerRequesterPerHour();
        return quota > 0
                && reviews.countByWorkspaceIdAndRequestedByIdAndOriginAndCreatedAtGreaterThanEqual(
                                workspaceId,
                                accountId,
                                ReviewOrigin.REQUEST,
                                clock.instant().minus(Duration.ofHours(1)))
                        >= quota;
    }
}
