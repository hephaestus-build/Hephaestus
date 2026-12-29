package de.tum.cit.aet.hephaestus.work.evidence;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public record AutomatedReviewReadinessReport(
        SourceContractVersion contractVersion,
        String catalogDigest,
        String itemKind,
        Instant manifestCapturedAt,
        Instant decidedAt,
        List<AutomatedReviewReadinessDecision> decisions,
        Map<String, AppliesWhenCheck> applicability) {
    public AutomatedReviewReadinessReport {
        applicability = Map.copyOf(applicability);
        Objects.requireNonNull(contractVersion, "contractVersion");
        Objects.requireNonNull(catalogDigest, "catalogDigest");
        if (!catalogDigest.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid catalog digest: " + catalogDigest);
        }
        Objects.requireNonNull(itemKind, "itemKind");
        Objects.requireNonNull(manifestCapturedAt, "manifestCapturedAt");
        Objects.requireNonNull(decidedAt, "decidedAt");
        decisions = List.copyOf(Objects.requireNonNull(decisions, "decisions"));
        if (decisions.isEmpty()) {
            throw new IllegalArgumentException("A readiness report requires at least one decision");
        }
        if (new HashSet<>(decisions.stream()
                                .map(AutomatedReviewReadinessDecision::practiceSlug)
                                .toList())
                        .size()
                != decisions.size()) {
            throw new IllegalArgumentException("A readiness report cannot repeat a practice");
        }
        if (decisions.stream().anyMatch(decision -> !decision.decidedAt().equals(decidedAt))) {
            throw new IllegalArgumentException("Every readiness decision must use the report decision time");
        }
    }

    /** A practice runs when its evidence is ready, its conditions are not proven absent. */
    public boolean runs(AutomatedReviewReadinessDecision decision) {
        var check = applicability.get(decision.practiceSlug());
        return decision.ready() && (check == null || !check.absent());
    }

    /** The same report for these practices only; the others ended or are decided elsewhere. */
    public AutomatedReviewReadinessReport of(Set<String> practiceSlugs) {
        return new AutomatedReviewReadinessReport(
                contractVersion,
                catalogDigest,
                itemKind,
                manifestCapturedAt,
                decidedAt,
                decisions.stream()
                        .filter(decision -> practiceSlugs.contains(decision.practiceSlug()))
                        .toList(),
                applicability.entrySet().stream()
                        .filter(check -> practiceSlugs.contains(check.getKey()))
                        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }
}
