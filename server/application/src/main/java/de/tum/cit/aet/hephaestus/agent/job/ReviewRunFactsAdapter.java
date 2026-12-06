package de.tum.cit.aet.hephaestus.agent.job;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRunFacts;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRunFactsQuery;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads what a review's latest job ran on from the job row and the usage ledger, with no work text. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewRunFactsAdapter implements ReviewRunFactsQuery {
    private final ReviewRuntimeRepository runtime;

    @Override
    public Optional<ReviewRunFacts> runFacts(long workspaceId, UUID reviewId) {
        var latest = runtime.latestJob(workspaceId, reviewId);
        if (latest.isEmpty()) return Optional.empty();
        var job = latest.getFirst();
        Map<String, List<String>> bySource = new LinkedHashMap<>();
        for (var limitation : runtime.limitations(workspaceId, job.id()))
            bySource.computeIfAbsent(limitation.source(), ignored -> new ArrayList<>())
                    .add(limitation.code());
        return Optional.of(new ReviewRunFacts(
                job.requestedModel(),
                runtime.recordedModels(workspaceId, reviewId),
                job.latencyMillis(),
                bySource.entrySet().stream()
                        .map(entry -> new ReviewRunFacts.SourceLimitations(entry.getKey(), entry.getValue()))
                        .toList()));
    }
}
