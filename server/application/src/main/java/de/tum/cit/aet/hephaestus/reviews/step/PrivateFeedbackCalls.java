package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Decides which private feedback calls a person can open or export now. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@NamedInterface(name = "review", propagate = false)
public class PrivateFeedbackCalls {
    private final OwnerScope owners;
    private final ReviewStepRepository steps;
    private final ResultHistoryQuery results;
    private final FeedbackModeQuery modes;
    private final AfterReview feedback;
    private final Removals removals;
    private final JsonMapper json;
    private final Results heldResults;

    // An account export already binds its transaction to the account. The journal requires a workspace binding.
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Set<UUID> readable(long workspaceId, long accountId, Collection<UUID> callIds) {
        if (callIds.isEmpty()) return Set.of();
        owners.ofWorkspaceJob(workspaceId);
        var ids = List.copyOf(callIds);
        var readable = new HashSet<UUID>();
        for (int from = 0; from < ids.size(); from += ResultHistoryQuery.MAX_LIMIT) {
            var group = ids.subList(from, Math.min(from + ResultHistoryQuery.MAX_LIMIT, ids.size()));
            var calls = steps.privateFeedbackPlans(workspaceId, accountId, group).stream()
                    .flatMap(row -> binding(row).stream())
                    .toList();
            readable.addAll(readable(workspaceId, accountId, calls));
        }
        return Set.copyOf(readable);
    }

    /**
     * The eraser binds an account. Find the affected jobs in a workspace transaction while the erasure holds the
     * copy fence, then clear their contents in the erasure's own transaction.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public List<UUID> jobsReadingEarlierResults(long workspaceId, Collection<UUID> resultIds) {
        if (resultIds.isEmpty()) return List.of();
        owners.ofWorkspaceJob(workspaceId);
        return steps.jobsReadingEarlierResults(
                workspaceId, resultIds.stream().map(UUID::toString).toArray(String[]::new));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void clearContents(long workspaceId, List<UUID> jobs) {
        if (!jobs.isEmpty()) steps.clearContents(workspaceId, jobs.toArray(UUID[]::new));
    }

    private Set<UUID> readable(long workspaceId, long accountId, List<Binding> calls) {
        if (calls.isEmpty()) return Set.of();
        var jobs = calls.stream().map(Binding::job).collect(Collectors.toSet());
        var heldJobs = removals.heldInSnapshot(Removals.Held.REVIEW_JOB, jobs);
        var resultIds = calls.stream()
                .flatMap(call -> Stream.concat(call.results().stream(), call.priorResults().stream()))
                .collect(Collectors.toSet());
        var heldResults = removals.heldInSnapshot(Removals.Held.RESULT, resultIds);
        var current = results.findAll(workspaceId, resultIds, accountId, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        var practices = current.values().stream()
                .map(ResultHistoryEntry::practiceId)
                .distinct()
                .toList();
        var enabled = practices.isEmpty() ? Map.<Long, FeedbackMode>of() : modes.effectiveModes(workspaceId, practices);
        var allowedResults = current.values().stream()
                .filter(row -> !heldResults.contains(row.resultId())
                        && enabled.getOrDefault(row.practiceId(), FeedbackMode.OFF) != FeedbackMode.OFF)
                .map(ResultHistoryEntry::resultId)
                .collect(Collectors.toSet());
        var allowedPriorResults = current.values().stream()
                .filter(row -> allowedResults.contains(row.resultId())
                        && !row.activeMarks().contains(ResultMarkKind.INCORRECT))
                .map(ResultHistoryEntry::resultId)
                .collect(Collectors.toSet());
        var earlier = calls.stream().flatMap(call -> call.earlier().stream()).collect(Collectors.toSet());
        var heldEarlier = removals.heldInSnapshot(Removals.Held.FEEDBACK, earlier);
        earlier.removeAll(heldEarlier);
        var allowedEarlier =
                earlier.isEmpty() ? Set.<UUID>of() : feedback.readableEarlierFeedback(workspaceId, accountId, earlier);
        return calls.stream()
                .filter(call -> !heldJobs.contains(call.job())
                        && allowedResults.containsAll(call.results())
                        && allowedPriorResults.containsAll(call.priorResults())
                        && allowedEarlier.containsAll(call.earlier()))
                .map(Binding::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Holds what the private model will read while its journal call starts. */
    boolean holdEarlierResults(long workspace, long account, JsonNode plan) {
        var ids = priorResults(plan);
        if (ids.isEmpty()) return true;
        var held = heldResults.hold(workspace, ids);
        return ids.stream().allMatch(id -> held.get(id) instanceof Results.Held.Stands)
                && results.findAll(workspace, ids, account, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)
                        .keySet()
                        .containsAll(ids);
    }

    private record Binding(UUID id, UUID job, Set<UUID> results, Set<UUID> earlier, Set<UUID> priorResults) {}

    private Optional<Binding> binding(ReviewStepRepository.PrivateFeedbackPlan row) {
        var plan = json.readTree(row.getBinding());
        return ids(plan.path("results"))
                .filter(results -> !results.isEmpty())
                .flatMap(results -> ids(plan.path("history"))
                        .map(earlier ->
                                new Binding(row.getId(), row.getJobId(), results, earlier, priorResults(plan))));
    }

    private static Set<UUID> priorResults(JsonNode plan) {
        return plan.path("earlier").propertyNames().stream()
                .map(UUID::fromString)
                .collect(Collectors.toUnmodifiableSet());
    }

    private static Optional<Set<UUID>> ids(JsonNode values) {
        if (!values.isArray()) return Optional.empty();
        try {
            return Optional.of(values.valueStream()
                    .map(value -> UUID.fromString(value.asString("")))
                    .collect(Collectors.toUnmodifiableSet()));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
