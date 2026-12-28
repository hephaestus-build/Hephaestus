package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.agentruns.AgentCapacityProperties;
import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.handler.PublicationContextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.job.CompositionToolTrace;
import de.tum.cit.aet.hephaestus.mentor.job.ReviewCompositionContinuation;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackRepair;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.ChecksFull;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.composer.CompositionStop;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Closes what a composition left open. Each destination that the server routes and no prepared row decides is
 * withheld with the cause that stopped it, or handed on to another attempt while the cause passes and attempts are
 * left.
 */
@Service
@ConditionalOnAgentRuntime
public class CompositionClosing {
    private static final Logger log = LoggerFactory.getLogger(CompositionClosing.class);

    private final CompositionAdmissions compositionAdmissions;
    private final AgentCapacityProperties agentCapacity;
    private final AgentRuns runs;
    private final MeterRegistry meters;
    private final FeedbackRepair repairs;
    private final CompositionToolTrace toolTrace;
    private final CompositionPlans plans;

    public CompositionClosing(
            CompositionAdmissions compositionAdmissions,
            AgentCapacityProperties agentCapacity,
            AgentRuns runs,
            MeterRegistry meters,
            FeedbackRepair repairs,
            CompositionToolTrace toolTrace,
            CompositionPlans plans) {
        this.compositionAdmissions = compositionAdmissions;
        this.agentCapacity = agentCapacity;
        this.runs = runs;
        this.meters = meters;
        this.repairs = repairs;
        this.toolTrace = toolTrace;
        this.plans = plans;
    }

    /** The cause a destination stopped with, and the reason its withholding records. */
    private record Stop(CompositionStop cause, FeedbackStopReason reason) {
        static Stop of(CompositionStop cause) {
            return new Stop(cause, reasonOf(cause));
        }
    }

    /** The reason that a withholding records for its cause. A new cause does not compile until it has one here. */
    static FeedbackStopReason reasonOf(CompositionStop cause) {
        return switch (cause) {
            case NO_AI -> FeedbackStopReason.NO_AI;
            case STEP_LIMIT -> FeedbackStopReason.STEP_LIMIT;
            case INPUTS_ERASED -> FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
            case BUDGET,
                    DEADLINE,
                    MODEL_UNAVAILABLE,
                    NO_MODEL,
                    MODEL_REFUSED,
                    CONTEXT_WINDOW,
                    PUBLICATION_REFUSED,
                    NO_DECISION,
                    INPUTS_GONE,
                    RETRIES_EXHAUSTED,
                    PROVIDER,
                    CAPACITY,
                    ROUTING_UNAVAILABLE,
                    UNEXPECTED,
                    TEAM_AI_NOT_PERMITTED -> FeedbackStopReason.NOT_COMPOSED;
        };
    }

    private record Withholding(
            CompositionPlans.Plan plan, FeedbackDestination destination, Stop stop, List<FeedbackPackage> batches) {}

    /**
     * Whether this is the review's last attempt: a passing cause then withholds instead of handing the run on.
     *
     * @throws StaleRunException when the attempt's run is gone, because the job moved to a new run
     */
    public boolean lastAttempt(ResultAdmissionService.AdmissionIdentity attempt) {
        var fence = new AgentRunFence(attempt.runId(), attempt.workspaceId(), ReviewRunKind.epoch(attempt.attempt()));
        var run = runs.facts(fence.run()).orElseThrow(() -> new StaleRunException(fence));
        return run.spentAttempts() >= agentCapacity.reviewRetries();
    }

    /**
     * Withholds each destination the server routes and no prepared row decides, with the cause that stopped it: the
     * review on the work, and each private destination per practice. Read from the server again, so that it counts
     * what this attempt prepared. A passing cause before the retry limit withholds nothing.
     *
     * @return the passing cause that left a destination open for a retry, or null when the attempt can end
     */
    public @Nullable CompositionStop close(
            ReviewJob job,
            ResultAdmissionService.AdmissionIdentity identity,
            Map<FeedbackDestination, CompositionStop> stops) {
        return close(job, identity, stops, Map.of());
    }

    /** A keyless loop never decides another person's open session, even during a rolling upgrade. */
    public @Nullable CompositionStop close(
            ReviewJob job,
            ResultAdmissionService.AdmissionIdentity identity,
            Map<FeedbackDestination, CompositionStop> stops,
            Map<String, CompositionStop> sessions) {
        var scopes = plans.privateScopes(job, sessions.keySet());
        var attempt = new Attempt();
        attempt.tryClose(() -> closePlan(job, identity, null, stops, attempt));
        for (String scope : scopes) {
            var own = new LinkedHashMap<FeedbackDestination, CompositionStop>();
            for (var destination : List.of(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION)) {
                var cause = sessions.get(scope + "/" + destination);
                if (cause != null) {
                    own.put(destination, cause);
                    continue;
                }
                // Only an early end to the loop can stop sessions the server never offered.
                var shared = stops.get(destination);
                if (shared != null
                        && (shared.passing()
                                || shared == CompositionStop.NO_AI
                                || shared == CompositionStop.BUDGET
                                || shared == CompositionStop.INPUTS_GONE
                                || shared == CompositionStop.INPUTS_ERASED)) own.put(destination, shared);
            }
            attempt.tryClose(() -> closePlan(job, identity, scope, own, attempt));
        }
        return finish(job.getReviewId(), identity, attempt);
    }

    /** The run can pass on or end unrecorded only after every person's writes have had a chance. */
    private static final class Attempt {
        final List<Withholding> deferred = new ArrayList<>();

        @Nullable
        CompositionStop handedOn;

        boolean unrecorded;

        @Nullable
        RuntimeException failure;

        @SuppressWarnings("ReferenceEquality") // Throwable.addSuppressed rejects the same exception instance.
        void tryClose(Runnable close) {
            try {
                close.run();
            } catch (StaleRunException
                    | ResultAdmissionService.StaleAttemptException
                    | AdmissionConflictException lost) {
                // The route reports a stale run. A later attempt closes the remaining feedback.
                throw lost;
            } catch (RuntimeException failed) {
                if (failure == null) failure = failed;
                else if (failure != failed) failure.addSuppressed(failed);
            }
        }
    }

    private void closePlan(
            ReviewJob job,
            ResultAdmissionService.AdmissionIdentity identity,
            @Nullable String scope,
            Map<FeedbackDestination, CompositionStop> stops,
            Attempt attempt) {
        var plan = plans.current(job, identity, scope, false);
        if (plan == null) return;
        var confirmed = confirmed(job, plan, stops);
        var projected = routes(plan);
        var original = (confirmed.values().stream().anyMatch(CompositionClosing::failed)
                        || plan.state().nothingNew().keySet().stream()
                                .anyMatch(destination -> followsPrivateSession(projected, destination, confirmed)))
                ? plans.current(job, identity, scope, true)
                : null;
        close(job.getReviewId(), projected, original == null ? projected : routes(original), confirmed, attempt);
    }

    private void close(
            UUID reviewId,
            Routes projected,
            Routes unfiltered,
            Map<FeedbackDestination, CompositionStop> stops,
            Attempt attempt) {
        var plan = projected.plan();
        boolean last = lastAttempt(plan.identity());
        var destinations = new LinkedHashSet<>(projected.open().keySet());
        destinations.addAll(unfiltered.open().keySet());
        destinations.addAll(projected.plan().state().nothingNew().keySet());
        destinations.addAll(unfiltered.plan().state().nothingNew().keySet());
        destinations.addAll(stops.keySet());
        for (var destination : destinations) {
            var cause = stops.getOrDefault(destination, CompositionStop.NO_DECISION);
            var routes = failed(cause) || followsPrivateSession(projected, destination, stops) ? unfiltered : projected;
            if (!routes.requested().contains(destination.name())) continue;
            var owed = routes.open().getOrDefault(destination, List.of());
            var pending = routes.plan().state().nothingNew().getOrDefault(destination, List.of());
            if (destination == FeedbackDestination.ON_WORK
                    && routes.plan().state().publicReviewed()) {
                if (cause == CompositionStop.INPUTS_GONE || cause == CompositionStop.INPUTS_ERASED)
                    stopRepair(plan.identity().workspaceId(), reviewId, cause);
                else if (projected.plan().state().nothingNew().containsKey(destination))
                    stopRepair(plan.identity().workspaceId(), reviewId, CompositionStop.NO_DECISION);
                continue;
            }
            if (owed.isEmpty() && pending.isEmpty()) continue;
            // The read that next skipped may have recovered. Retry only if the server still owes a session.
            if (plan.scope() != null && !stops.containsKey(destination) && !owed.isEmpty())
                cause = CompositionStop.UNEXPECTED;
            var stop = owed.isEmpty()
                    ? new Stop(CompositionStop.NO_DECISION, FeedbackStopReason.NOTHING_NEW)
                    : cause != CompositionStop.NO_MODEL && owed.getFirst().routingUnavailable()
                            ? Stop.of(CompositionStop.ROUTING_UNAVAILABLE)
                            : stop(plan.identity(), destination, cause);
            var batches = batches(destination, stop.reason(), owed, pending);
            if (stop.cause().passing() && !last) {
                attempt.deferred.add(new Withholding(routes.plan(), destination, stop, batches));
                if (attempt.handedOn == null) attempt.handedOn = stop.cause();
                continue;
            }

            for (var batch : batches) {
                var write = withhold(routes.plan(), destination, stop, batch);
                if (write == Write.RECORDED) continue;
                if (write == Write.CHECKS_FULL || last) {
                    count(stop.cause(), "unrecorded", batch.composition().size());
                    attempt.unrecorded = true;
                } else {
                    attempt.deferred.add(new Withholding(routes.plan(), destination, stop, List.of(batch)));
                    attempt.handedOn = CompositionStop.UNEXPECTED;
                }
            }
        }
    }

    private @Nullable CompositionStop finish(
            UUID reviewId, ResultAdmissionService.AdmissionIdentity identity, Attempt attempt) {
        if (attempt.failure != null) throw attempt.failure;
        if (attempt.unrecorded) {
            // A retry cannot free space in the review history. Finish any smaller writes that still fit.
            for (var withholding : attempt.deferred) attempt.tryClose(() -> settle(withholding));
            if (attempt.failure != null) throw attempt.failure;
            stopRepair(identity.workspaceId(), reviewId, CompositionStop.UNEXPECTED);
            compositionAdmissions.markCompositionUnrecorded(identity);
            return null;
        }
        if (attempt.handedOn != null) count(attempt.handedOn, "handed_on", 1);
        return attempt.handedOn;
    }

    private void settle(Withholding withholding) {
        for (var batch : withholding.batches()) {
            if (withhold(withholding.plan(), withholding.destination(), withholding.stop(), batch) != Write.RECORDED)
                count(
                        withholding.stop().cause(),
                        "unrecorded",
                        batch.composition().size());
        }
    }

    private void stopRepair(long workspaceId, UUID reviewId, CompositionStop cause) {
        if (repairs.pending(workspaceId, reviewId)) repairs.stop(workspaceId, reviewId, cause.name());
    }

    private static List<FeedbackPackage> batches(
            FeedbackDestination destination, FeedbackStopReason reason, List<Open> owed, List<List<UUID>> pending) {
        var bases =
                owed.stream().map(Open::resultIds).filter(ids -> !ids.isEmpty()).toList();
        if (pending.isEmpty())
            return bases.stream()
                    .map(ids -> CompositionPackages.withheld(destination, reason, ids))
                    .toList();
        return List.of(
                bases.isEmpty()
                        ? CompositionPackages.withheldBatch(destination, reason, pending)
                        : CompositionPackages.withPrivateWithholdings(
                                CompositionPackages.withheldBatch(destination, reason, bases), destination, pending));
    }

    private static boolean failed(CompositionStop stop) {
        return stop != CompositionStop.NO_DECISION;
    }

    private static boolean followsPrivateSession(
            Routes projected, FeedbackDestination destination, Map<FeedbackDestination, CompositionStop> stops) {
        // A session that never published still owes every practice it would have seen without an answer.
        // Keep the routing decision when the server closed the destination before any session.
        return destination != FeedbackDestination.ON_WORK
                && projected.plan().state().nothingNew().containsKey(destination)
                && (stops.containsKey(destination) || projected.open().containsKey(destination));
    }

    private record Routes(
            CompositionPlans.Plan plan, Set<String> requested, Map<FeedbackDestination, List<Open>> open) {}

    private Routes routes(CompositionPlans.Plan plan) {
        // Routing narrows the request, while closing also owes the practices routed out before composition.
        var requested = Set.copyOf(plan.request().destinations.keySet());
        var open = open(plan).stream()
                .collect(Collectors.groupingBy(Open::destination, LinkedHashMap::new, Collectors.toList()));
        return new Routes(plan, requested, open);
    }

    /**
     * The stops as the server confirms them. A loop reports that the inputs are gone only because the server said so; a
     * report the retained inputs contradict counts as a failure of the loop, never as an erasure.
     */
    private Map<FeedbackDestination, CompositionStop> confirmed(
            ReviewJob job, CompositionPlans.Plan plan, Map<FeedbackDestination, CompositionStop> stops) {
        if (stops.values().stream()
                .noneMatch(stop -> stop == CompositionStop.INPUTS_GONE || stop == CompositionStop.INPUTS_ERASED))
            return stops;
        CompositionStop actual;
        try {
            plans.basis(job, plan);
            actual = CompositionStop.UNEXPECTED;
        } catch (ReviewCompositionContinuation.InputsUnavailableException unavailable) {
            actual = unavailable.erased() ? CompositionStop.INPUTS_ERASED : CompositionStop.INPUTS_GONE;
        }
        var confirmed = new LinkedHashMap<FeedbackDestination, CompositionStop>();
        for (var entry : stops.entrySet()) {
            boolean inputs = entry.getValue() == CompositionStop.INPUTS_GONE
                    || entry.getValue() == CompositionStop.INPUTS_ERASED;
            confirmed.put(entry.getKey(), inputs ? actual : entry.getValue());
        }
        return confirmed;
    }

    /** Closes every open destination with one cause, without composing. */
    public @Nullable CompositionStop withholdOpen(
            ReviewJob job, ResultAdmissionService.AdmissionIdentity identity, CompositionStop stop) {
        var reviewId = job.getReviewId();
        repairs.stop(job.getWorkspaceId(), reviewId, stop.name());
        var all = new LinkedHashMap<FeedbackDestination, CompositionStop>();
        for (var destination : FeedbackDestination.values()) all.put(destination, stop);
        var attempt = new Attempt();
        var scopes = compositionAdmissions.privateScopes(job);
        attempt.tryClose(() -> withholdPlan(job, plans.current(job, identity, null, true), all, attempt));
        for (String scope : scopes)
            attempt.tryClose(() -> withholdPlan(job, plans.current(job, identity, scope, true), all, attempt));
        return finish(reviewId, identity, attempt);
    }

    private void withholdPlan(
            ReviewJob job,
            CompositionPlans.@Nullable Plan plan,
            Map<FeedbackDestination, CompositionStop> all,
            Attempt attempt) {
        if (plan == null) return;
        var routes = routes(plan);
        close(job.getReviewId(), routes, routes, confirmed(job, plan, all), attempt);
    }

    /**
     * The reason a destination's withholding records for its cause. A refused publication records the reason the
     * server refused it for, as this attempt's trace keeps it; every other cause records its own.
     */
    private Stop stop(
            ResultAdmissionService.AdmissionIdentity identity, FeedbackDestination destination, CompositionStop cause) {
        if (destination != FeedbackDestination.ON_WORK || cause != CompositionStop.PUBLICATION_REFUSED)
            return Stop.of(cause);
        try {
            return toolTrace.decisions(identity).stream()
                    .filter(decision -> decision.destination() == destination && decision.refusal() != null)
                    .reduce((earlier, later) -> later)
                    .map(decision -> new Stop(cause, Objects.requireNonNull(decision.refusal())))
                    .orElse(Stop.of(cause));
        } catch (ReviewCompositionContinuation.InputsUnavailableException unreadable) {
            // The trace expired or was erased with its capsule: the withholding is recorded now, with the cause's
            // reason.
            return Stop.of(cause);
        }
    }

    /** A destination no prepared row decides, with the results a withholding there rests on. */
    private record Open(FeedbackDestination destination, List<UUID> resultIds, boolean routingUnavailable) {}

    private List<Open> open(CompositionPlans.Plan plan) {
        var state = plan.state();
        var request = plan.request();
        var open = new ArrayList<Open>();
        if (request.open("ON_WORK")
                && !state.publicReviewed()
                && state.results().stream().anyMatch(ReviewOnWork::publicNotMet))
            open.add(new Open(FeedbackDestination.ON_WORK, state.publicBasis(), false));
        // A destination whose routing read failed is still owed a decision. If it is withheld, preparation reads its
        // routing again and records the server's own reason when the destination is not eligible.
        state.unavailablePrivate().forEach((destination, bases) -> {
            if (request.open(destination.name())) bases.forEach(ids -> open.add(new Open(destination, ids, true)));
        });
        var routes = PrivateFeedback.closeUnrouted(request, state, new ArrayList<>());
        routes.forEach((slug, destinations) -> {
            for (String destination : destinations)
                open.add(new Open(FeedbackDestination.valueOf(destination), notMet(state, slug), false));
        });
        return open;
    }

    private enum Write {
        RECORDED,
        REFUSED,
        CHECKS_FULL
    }

    private Write withhold(
            CompositionPlans.Plan plan, FeedbackDestination destination, Stop stop, FeedbackPackage batch) {
        int pieces = batch.composition().size();
        try {
            compositionAdmissions.publishPackage(plan.identity(), batch);
            if (stop.reason() != FeedbackStopReason.NOTHING_NEW) count(stop.cause(), "withheld", pieces);
            return Write.RECORDED;
        } catch (AdmissionConflictException | PublicationContextRefusedException refused) {
            recordRefusal(plan, destination, stop, pieces, refused);
            return Write.REFUSED;
        } catch (ResponseStatusException refused) {
            if (refused.getStatusCode().value() != HttpStatus.CONFLICT.value()) throw refused;
            recordRefusal(plan, destination, stop, pieces, refused);
            return refused.getCause() instanceof ChecksFull ? Write.CHECKS_FULL : Write.REFUSED;
        }
    }

    private void recordRefusal(
            CompositionPlans.Plan plan,
            FeedbackDestination destination,
            Stop stop,
            int pieces,
            RuntimeException cause) {
        count(stop.cause(), "refused", pieces);
        log.error(
                "The server refused to record a withheld {} piece: jobId={}, reason={}",
                destination,
                plan.identity().jobId(),
                cause.getClass().getSimpleName());
    }

    private void count(CompositionStop cause, String outcome, int pieces) {
        meters.counter(AgentMetrics.AGENT_JOB_COMPOSITION_STOPPED, "cause", cause.tag(), "outcome", outcome)
                .increment(pieces);
    }

    private static List<UUID> notMet(Admission state, String slug) {
        return state.results().stream()
                .filter(result -> slug.equals(Js.string(result.path("practiceSlug")))
                        && "NOT_MET".equals(Js.string(result.path("outcome"))))
                .map(result -> UUID.fromString(Evidence.text(result.path("resultId"))))
                .toList();
    }
}
