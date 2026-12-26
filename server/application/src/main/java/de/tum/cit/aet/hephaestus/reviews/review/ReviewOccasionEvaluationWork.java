package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationClockStep;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.work.api.ItemEventTiming;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ReviewOccasionEvaluationWork implements EvaluationWork, EvaluationClockStep {

    private final ReviewOccasionRepository repository;
    private final ReviewOccasionPass reaper;
    private final OwnerScope owners;
    private final ReviewRequestTransactions transactions;
    private final Clock clock;
    private final ItemEventTiming properties;
    private final ReviewStarts reviewStarts;

    @Override
    public List<Item> items(List<Long> workspaceIds) {
        if (workspaceIds.isEmpty()) return List.of();
        Instant now = clock.instant();
        boolean reviewsEnabled = reviewStarts.enabled();
        return workspaceIds.stream()
                .flatMap(ws -> transactions
                        .read(() -> {
                            owners.ofWorkspaceJob(ws);
                            return repository
                                    .findEvaluationWork(
                                            ws, properties.pendingLapseAfter().toSeconds(), reviewsEnabled)
                                    .stream()
                                    .map(row -> item(row, now))
                                    .toList();
                        })
                        .stream())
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
