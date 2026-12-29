package de.tum.cit.aet.hephaestus.aimodels.usage;

import de.tum.cit.aet.hephaestus.agentruns.run.model.AttemptWork;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCallUsage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewCosts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ReviewSpend;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.agentruns.usage.ModelCallFailure;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientRequestException;

/**
 * {@link RunModelUsage} from the ledger. Reads join the caller's transaction; {@code latestFailure} and the
 * reads of a review's usage and spend open a read-only one when there is none.
 */
@Service
@RequiredArgsConstructor
class RunModelUsageAdapter implements RunModelUsage, ReviewCosts {

    private final LlmUsageRecorder recorder;
    private final LlmUsageEventRepository events;

    @Override
    public @Nullable ModelCallFailure latestFailure(long workspaceId, UUID runId, int epoch) {
        return recorder.latestFailure(workspaceId, runId, epoch);
    }

    @Override
    public @Nullable ProviderOutage latestMentorAttemptOutage(long workspaceId, UUID attemptId, int attempt) {
        // A failure that a later call made good does not count, so only the last call is read.
        return events.findFirstByWorkspaceIdAndSourceTypeAndSourceIdAndSourceAttemptOrderByStartedAtDescIdDesc(
                        workspaceId, UsageSourceType.MENTOR_ATTEMPT, attemptId, attempt)
                .map(LlmUsageEvent::getCallFailure)
                // A local deadline, an interruption or our own capacity can also leave a call without a status.
                // The proxy records a failed upstream connection by the exception's simple name.
                .filter(failure -> failure.kind().equals(ModelCallFailure.UPSTREAM_STATUS)
                        || failure.kind().equals(ModelCallFailure.UPSTREAM_STALLED)
                        || failure.kind().equals(ModelCallFailure.UPSTREAM_PAUSED)
                        || failure.kind().equals(WebClientRequestException.class.getSimpleName()))
                .map(ProviderOutage::of)
                .orElse(null);
    }

    @Override
    public @Nullable BigDecimal turnAttemptCost(long workspaceId, UUID turnId, int attempt) {
        return events.sumAttemptCost(workspaceId, UsageSourceType.CONVERSATION_TURN.name(), turnId, attempt);
    }

    @Override
    public AttemptWork reviewAttemptWork(long workspaceId, UUID jobId, int attempt) {
        var calls = events.countReviewCalls(workspaceId, jobId, attempt);
        return new AttemptWork(calls.getCalls(), calls.getInputTokens(), calls.getOutputTokens());
    }

    @Override
    public long mentorAttemptCalls(long workspaceId, UUID attemptId, int leaseEpoch) {
        return events.countAttemptCalls(workspaceId, UsageSourceType.MENTOR_ATTEMPT.name(), attemptId, leaseEpoch);
    }

    @Override
    public List<ReviewCallUsage> reviewUsage(long workspaceId, Set<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return List.of();
        return events.reviewUsage(workspaceId, reviewIds.toArray(UUID[]::new)).stream()
                .map(LlmUsageEventRepository.ReviewUsageRow::usage)
                .toList();
    }

    @Override
    public Map<UUID, String> reviewModels(long workspaceId, Set<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        return events.reviewModels(workspaceId, reviewIds).stream()
                .collect(Collectors.groupingBy(
                        LlmUsageEventRepository.ReviewModel::reviewId,
                        Collectors.mapping(LlmUsageEventRepository.ReviewModel::model, Collectors.joining(", "))));
    }

    @Override
    public @Nullable BigDecimal meanReviewCost(long workspaceId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return null;
        return events.meanReviewCost(workspaceId, reviewIds.toArray(UUID[]::new));
    }

    @Override
    public ReviewSpend reviewSpend(long workspaceId, UUID reviewId) {
        return events.reviewSpend(workspaceId, reviewId);
    }
}
