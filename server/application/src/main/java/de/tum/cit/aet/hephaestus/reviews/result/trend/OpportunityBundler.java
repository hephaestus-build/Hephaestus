package de.tum.cit.aet.hephaestus.reviews.result.trend;

import de.tum.cit.aet.hephaestus.reviews.result.ResultView;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class OpportunityBundler {
    private OpportunityBundler() {}

    static Bundles bundle(List<ResultView> results, Instant cutoff, int bundleSize) {
        return bundle(opportunities(results, cutoff), bundleSize);
    }

    static Bundles bundleSelected(List<ResultView> selected, Instant cutoff, int bundleSize) {
        return bundle(selectedOpportunities(selected, cutoff), bundleSize);
    }

    private static Bundles bundle(List<EvidenceOpportunity> all, int bundleSize) {
        var decided = all.stream().filter(EvidenceOpportunity::decided).toList();
        var current = tagged(decided.stream().limit(bundleSize).toList(), TrendBundle.CURRENT);
        var previous =
                tagged(decided.stream().skip(bundleSize).limit(bundleSize).toList(), TrendBundle.PREVIOUS);
        Map<Long, TrendBundle> bundles = new LinkedHashMap<>();
        current.forEach(o -> bundles.put(o.key(), TrendBundle.CURRENT));
        previous.forEach(o -> bundles.put(o.key(), TrendBundle.PREVIOUS));
        var trail = all.stream()
                .map(o -> o.withBundle(bundles.getOrDefault(o.key(), TrendBundle.OLDER)))
                .sorted(Comparator.comparing(EvidenceOpportunity::occurredAt))
                .toList();
        return new Bundles(current, previous, trail);
    }

    static List<EvidenceOpportunity> opportunities(List<ResultView> results, Instant cutoff) {
        return opportunities(results, cutoff, false);
    }

    /**
     * The opportunities of results that no newer result replaced. Nothing on a view says whether one did, so the caller
     * leaves a replaced result out. A result of migrated history is no opportunity.
     */
    static List<EvidenceOpportunity> opportunities(List<ResultView> results, Instant cutoff, boolean selfSelected) {
        return byItem(
                results.stream()
                        .filter(v -> !v.result().migratedHistory())
                        .filter(v -> (v.review().getOrigin() == ReviewOrigin.REQUEST
                                        || v.review().getOrigin() == ReviewOrigin.BACKFILL)
                                == selfSelected)
                        .toList(),
                cutoff);
    }

    /**
     * The opportunities of rows a standing reader already selected, without the filters of {@link #opportunities}: a
     * live run that the result of a requested review replaced, or an outcome recorded before the current result model.
     * Only the standing reads these. Feedback resolution keeps {@link #opportunities}.
     */
    static List<EvidenceOpportunity> selectedOpportunities(List<ResultView> selected, Instant cutoff) {
        return byItem(selected, cutoff);
    }

    private static List<EvidenceOpportunity> byItem(List<ResultView> admitted, Instant cutoff) {
        Map<Long, List<ResultView>> byItem = new LinkedHashMap<>();
        admitted.stream()
                .filter(v -> !v.result().recordedAt().isBefore(cutoff))
                .forEach(v -> byItem.computeIfAbsent(v.result().itemId(), id -> new ArrayList<>())
                        .add(v));
        return byItem.entrySet().stream()
                .map(e -> {
                    var latest = e.getValue().stream()
                            .max(Comparator.comparing(v -> v.result().recordedAt()))
                            .orElseThrow();
                    var outcomes = e.getValue().stream()
                            .map(v -> OutcomeVector.of(v.result().outcome()))
                            .reduce(OutcomeVector.EMPTY, OutcomeVector::plus);
                    return new EvidenceOpportunity(
                            new ItemKind(latest.item().kind()),
                            e.getKey(),
                            latest.review().getId(),
                            latest.result().id(),
                            latest.result().recordedAt(),
                            outcomes,
                            TrendBundle.OLDER);
                })
                .sorted(Comparator.comparing(EvidenceOpportunity::occurredAt)
                        .thenComparingLong(EvidenceOpportunity::itemId)
                        .reversed())
                .toList();
    }

    static List<EvidenceOpportunity> cappedTrail(List<EvidenceOpportunity> trail, int bundleSize) {
        int cap = 2 * bundleSize + 4, decided = 0;
        for (int i = trail.size() - 1; i >= 0; i--) {
            if (trail.get(i).decided()) decided++;
            if (decided == cap) return trail.subList(i, trail.size());
        }
        return trail;
    }

    private static List<EvidenceOpportunity> tagged(List<EvidenceOpportunity> opportunities, TrendBundle bundle) {
        return opportunities.stream().map(o -> o.withBundle(bundle)).toList();
    }

    record Bundles(
            List<EvidenceOpportunity> current, List<EvidenceOpportunity> previous, List<EvidenceOpportunity> trail) {
        int opportunitiesUntilComparable(int bundleSize, int minimumBundleSize) {
            return Math.max(0, bundleSize - current.size()) + Math.max(0, minimumBundleSize - previous.size());
        }
    }
}
