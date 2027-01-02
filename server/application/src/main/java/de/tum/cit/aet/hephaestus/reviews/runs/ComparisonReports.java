package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.usage.run.model.ReviewCosts;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialComparisons.Report;
import de.tum.cit.aet.hephaestus.reviews.runs.model.Review;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What a comparison of two versions on one saved case shows, and to whom. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ComparisonReports {
    private final OwnerScope owners;
    private final AvailableCases cases;
    private final ReviewRepository reviews;
    private final ReviewRuntimeQuery runtime;
    private final ReviewCosts costs;
    private final ReviewRequestTransactions transactions;
    private final OpenWork work;

    Report report(PersonAct act, long ws, UUID comparison) {
        var report = transactions.read(() -> stored(act, ws, comparison));
        var saved = report.saved();
        // The tool of the work can be asked, so no transaction is open here.
        return work.opens(ws, act, Long.parseLong(saved.itemId()))
                ? report
                : new Report(
                        saved.withoutWork(),
                        report.startedAt(),
                        report.reviewIds(),
                        report.costsUsd(),
                        report.models());
    }

    private Report stored(PersonAct act, long ws, UUID comparison) {
        long owner = owners.fromPrincipal(act);
        var trials = trials(ws, owner, comparison);
        var first = trials.getFirst();
        var savedCase = cases.require(ws, owner, Objects.requireNonNull(first.getSavedCaseId()));
        var ids = ids(trials);
        Map<UUID, BigDecimal> measured = new HashMap<>();
        runtime.usageByReview(ws, Set.copyOf(ids)).forEach((id, usage) -> {
            BigDecimal cost = usage.costUsd();
            if (cost != null && !usage.includesUpperBound()) measured.put(id, cost);
        });
        return new Report(
                cases.saved(savedCase).orElseThrow(AvailableCases::unknown),
                first.getCreatedAt(),
                ids,
                Map.copyOf(measured),
                costs.reviewModels(ws, Set.copyOf(ids)));
    }

    List<UUID> reviewIds(long ws, long owner, UUID comparison) {
        return ids(trials(ws, owner, comparison));
    }

    /** The trials that still name their case, in the order of the versions. Their request keys derive from the ID. */
    private List<Review> trials(long ws, long owner, UUID comparison) {
        var keys = List.of(
                TrialComparisonsService.trialKey(comparison, 1), TrialComparisonsService.trialKey(comparison, 2));
        var trials = reviews.findByWorkspaceIdAndRequestedByIdAndRequestKeyIn(ws, owner, keys).stream()
                .filter(review -> review.getSavedCaseId() != null)
                .sorted(Comparator.comparingInt(review -> keys.indexOf(review.getRequestKey())))
                .toList();
        if (trials.isEmpty()) throw AvailableCases.unknown();
        return trials;
    }

    private static List<UUID> ids(List<Review> trials) {
        return trials.stream().map(Review::getId).toList();
    }
}
