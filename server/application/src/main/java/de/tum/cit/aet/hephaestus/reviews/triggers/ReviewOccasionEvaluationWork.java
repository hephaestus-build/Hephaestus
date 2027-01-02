package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventTiming;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationClockStep;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewOccasionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class ReviewOccasionEvaluationWork implements EvaluationWork, EvaluationClockStep {

    private final ReviewOccasionRepository repository;
    private final ReviewOccasionPass reaper;
    private final Clock clock;
    private final ItemEventTiming properties;
    private final ReviewStarts reviewStarts;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return List.of();
        Instant now = clock.instant();
        boolean reviewsEnabled = reviewStarts.enabled();
        return repository
                .findEvaluationWork(
                        workspaceIds.toArray(Long[]::new),
                        properties.pendingLapseAfter().toSeconds(),
                        reviewsEnabled)
                .stream()
                .map(row -> item(row, now))
                .toList();
    }

    @Override
    public void advance(Instant instant) {
        reaper.advance(instant);
    }

    private static Item item(Row row, Instant now) {
        var due = row.getFutureDueAt();
        return new Item("review_occasion", row.getId(), row.getState(), due != null && !due.isBefore(now) ? due : null);
    }
}
