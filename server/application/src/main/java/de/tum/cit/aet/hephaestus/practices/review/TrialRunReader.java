package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersionLimitations;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialCostDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialLimitationDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialRunDTO;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRunFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRunFactsQuery;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRuntimeQuery;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * What a trial's run used and cost, from its job and the usage ledger, so a benchmark can score it beside its outcome
 * (ADR 0165, amendment of 2026-12-06). It reads no work text and stores nothing.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialRunReader {
    private final ReviewRuntimeQuery runtime;
    private final ReviewRunFactsQuery runFacts;
    private final SubmittedVersionLimitations versionLimitations;

    /** What the trial's run used; null before it has a job. */
    @Nullable TrialRunDTO run(long workspaceId, Review review, @Nullable ItemRef item) {
        var facts = runFacts.runFacts(workspaceId, review.getId()).orElse(null);
        if (facts == null) return null;
        return new TrialRunDTO(
                facts.requestedModel(),
                facts.recordedModels(),
                facts.latencyMillis(),
                runtime.usage(workspaceId, review.getId()).calls(),
                limitations(workspaceId, review, item, facts));
    }

    /**
     * What a finished trial's calls cost, summed from its ledger rows. Unknown while it runs, and when a call has
     * neither a price nor a bound.
     */
    @Nullable TrialCostDTO cost(long workspaceId, Review review) {
        if (!review.getStatus().isTerminal()) return null;
        var usage = runtime.usage(workspaceId, review.getId());
        @Nullable BigDecimal amount = usage.costUsd();
        return usage.priced() && amount != null
                ? new TrialCostDTO(amount, "USD", usage.includesUpperBound())
                : null;
    }

    /**
     * What the reviewed work's capture could not include, by kind. A submitted version of team work keeps a count for
     * each kind, which the version's own snapshots recorded; the version never changes, so that is what the trial read.
     * Other work records each kind once per source.
     */
    private List<TrialLimitationDTO> limitations(
            long workspaceId, Review review, @Nullable ItemRef item, ReviewRunFacts facts) {
        var version = item != null && item.kind().isTeamWork()
                ? SubmittedVersions.Ref.of(item.sourceId(), review.getItemVersion())
                : null;
        Map<String, Long> counts = new TreeMap<>();
        if (version != null) counts.putAll(versionLimitations.limitationCounts(workspaceId, version));
        else facts.limitations().forEach(source -> source.codes().forEach(code -> counts.merge(code, 1L, Long::sum)));
        return counts.entrySet().stream()
                .map(entry -> new TrialLimitationDTO(entry.getKey(), entry.getValue()))
                .toList();
    }
}
