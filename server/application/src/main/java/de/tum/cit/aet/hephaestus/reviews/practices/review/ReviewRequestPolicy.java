package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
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
    private final PracticeReviewCoverageService coverage;
    private final Clock clock;
    private final ReviewGate gate;

    /**
     * Why a member's request for a review of the item is refused, if it is. The review request asks before its pin and
     * again under the workspace lock, so no other request of the workspace changes the counts until its review is
     * recorded.
     */
    public Optional<ReviewRequestReason> refusal(ReviewWorkspace workspace, long itemId, long accountId) {
        long workspaceId = workspace.id();
        var refusal = gate.refusal(workspace, ReviewOrigin.REQUEST);
        if (refusal.isPresent()) return Optional.of(refusal.orElseThrow().eventReason());
        if (!coverage.eligibleAccountIds(workspaceId).contains(accountId))
            return Optional.of(ReviewRequestReason.MEMBER_AI_DECLINED);
        var now = clock.instant();
        if (quotaExhausted(workspaceId, accountId)) return Optional.of(ReviewRequestReason.REQUESTER_QUOTA_EXHAUSTED);
        int cooldown = workspace.reviewSettings().resolveCooldownMinutes(properties.cooldownMinutes());
        if (cooldown > 0
                && reviews.existsByWorkspaceIdAndItemIdAndOriginAndCreatedAtGreaterThanEqual(
                        workspaceId, itemId, ReviewOrigin.REQUEST, now.minus(Duration.ofMinutes(cooldown))))
            return Optional.of(ReviewRequestReason.REQUEST_COOLDOWN_ACTIVE);
        // A trial on the same work holds nothing that the developer's own request would.
        if (reviews.existsByWorkspaceIdAndItemIdAndStatusInAndOriginNot(
                workspaceId, itemId, List.of(ReviewStatus.QUEUED, ReviewStatus.RUNNING), ReviewOrigin.TRIAL))
            return Optional.of(ReviewRequestReason.CONCURRENT_DUPLICATE);
        return Optional.empty();
    }

    /**
     * Whether the member asked for as many reviews in the last hour as one person may. It is the only part of the policy
     * that a team's review keeps: team work reaches AI by the course rule, not the member's choice (ADR 0165), and one
     * review of each version replaces the cooldown and the duplicate check. A person's and a team's requests count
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
