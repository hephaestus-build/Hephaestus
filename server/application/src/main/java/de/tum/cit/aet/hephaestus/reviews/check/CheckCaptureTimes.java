package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** When the review of each permitted check read the work. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckCaptureTimes {
    private final ReviewPracticeRepository practices;

    /**
     * By check id, when the review of each of {@code rows} that {@code checks} permits read its sources. A row whose
     * review recorded no time is absent.
     */
    Map<UUID, Instant> of(long workspaceId, List<ReviewCheck> rows, Map<UUID, CheckSourceAuthorization.Check> checks) {
        var permitted = rows.stream()
                .filter(row -> row.getWorkspaceId() == workspaceId)
                .filter(row -> {
                    var check = checks.get(row.getId());
                    return check != null && check.permitted();
                })
                .toList();
        if (permitted.isEmpty()) return Map.of();
        Map<ReviewItem.Id, Instant> times = new HashMap<>();
        for (var capture : practices.sourceCaptures(
                workspaceId,
                permitted.stream().map(ReviewCheck::getReviewId).distinct().toArray(UUID[]::new),
                permitted.stream().map(ReviewCheck::getItemId).distinct().toArray(Long[]::new))) {
            var decision = capture.decision();
            var at = decision == null ? null : CheckFreshness.decidedAt(decision);
            if (at != null)
                times.put(new ReviewItem.Id(capture.reviewId(), capture.practiceId(), capture.itemId()), at);
        }
        Map<UUID, Instant> byCheck = new HashMap<>();
        for (var row : permitted) {
            var at = times.get(new ReviewItem.Id(row.getReviewId(), row.getPracticeId(), row.getItemId()));
            if (at != null) byCheck.put(row.getId(), at);
        }
        return byCheck;
    }
}
