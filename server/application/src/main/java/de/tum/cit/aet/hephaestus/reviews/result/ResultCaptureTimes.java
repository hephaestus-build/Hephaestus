package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** When the review of each permitted result read the work. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResultCaptureTimes {
    private final ReviewPracticeRepository practices;

    /**
     * By result id, when the review of each of {@code rows} that {@code checks} permits read its sources. A row whose
     * review recorded no time is absent.
     */
    Map<UUID, Instant> of(long workspaceId, List<Result> rows, Map<UUID, ResultSourceAuthorization.Check> checks) {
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
                permitted.stream().map(Result::getReviewId).distinct().toArray(UUID[]::new),
                permitted.stream().map(Result::getItemId).distinct().toArray(Long[]::new))) {
            var decision = capture.decision();
            var at = decision == null ? null : ResultFreshness.decidedAt(decision);
            if (at != null)
                times.put(new ReviewItem.Id(capture.reviewId(), capture.practiceId(), capture.itemId()), at);
        }
        Map<UUID, Instant> byResult = new HashMap<>();
        for (var row : permitted) {
            var at = times.get(new ReviewItem.Id(row.getReviewId(), row.getPracticeId(), row.getItemId()));
            if (at != null) byResult.put(row.getId(), at);
        }
        return byResult;
    }
}
