package de.tum.cit.aet.hephaestus.aimodels.agent.proxy;

import de.tum.cit.aet.hephaestus.agentruns.gateway.GatewayLimits;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.aimodels.agent.config.ConfigSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.agent.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorCallSources;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.agent.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.agent.scan.ScanBudget;
import de.tum.cit.aet.hephaestus.reviews.practices.review.PracticeReviewProperties;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewSnapshotQuery;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class ScanCallGuard {
    private final ReviewJobRepository jobs;
    private final AgentRuns runs;
    private final ReviewSnapshotQuery reviews;
    private final ScanBudget budget;
    private final GatewayLimits gatewayLimits;
    private final ObjectMapper mapper;
    private final PracticeReviewProperties practiceReview;
    private final LlmUsageEventRepository usage;

    /** How many times the loop's own budget an attempt's review calls may take before the proxy refuses them. */
    static final int WORK_MARGIN = 2;

    static final String ATTEMPT_WORK_SPENT =
            "This review attempt has used the most model work that its practices may take; it makes no more model calls.";
    private final ScanCallLeases leases;
    private final MentorCallSources mentorCalls;

    /**
     * How many model calls a person's mentor attempt makes in one lease epoch: its runner asks once, and once more with a
     * lean call when the output limit cut the first answer.
     */
    static final int MENTOR_CALLS_PER_EPOCH = 2;

    /** A team's runner asks once, and once more when a reply fails its check. */
    static final int TEAM_MENTOR_CALLS_PER_EPOCH = 2;

    /** How long a call waits before it asks again for the lease that its attempt's previous call holds. */
    static final Duration LEASE_POLL = Duration.ofMillis(200);

    public Optional<Lease> acquire(ProxyRouting route, byte[] body) {
        var attempt = route.attempt();
        Long workspace = route.workspaceId();
        if (workspace == null
                || attempt.sourceType() == UsageSourceType.CONVERSATION_TURN
                || attempt.sourceType() == UsageSourceType.PROBE) return Optional.empty();
        if (attempt.sourceType() == UsageSourceType.MENTOR_ATTEMPT) {
            requireWithinMentorWork(route, workspace);
            return Optional.empty();
        }
        var job = jobs.findCall(attempt.sourceId(), workspace).orElseThrow(ScanCallGuard::refused);
        var review = reviews.find(workspace, job.reviewId()).orElseThrow(ScanCallGuard::refused);
        if (review.kind() != ReviewKind.SCAN) {
            requireWithinAttemptWork(job, route);
            return Optional.empty();
        }
        // The attempt's previous call holds the lease, on this replica or another; waiting for it counts against the
        // same work deadline.
        Instant deadline = Objects.requireNonNull(route.workDeadline());
        UUID lease;
        while ((lease = leases.take(job.id(), workspace).orElse(null)) == null) {
            if (!Instant.now().plus(LEASE_POLL).isBefore(deadline)) throw workTimeOver(null);
            try {
                Thread.sleep(LEASE_POLL);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw workTimeOver(interrupted);
            }
        }
        try {
            job = jobs.findCall(job.id(), workspace).orElseThrow(ScanCallGuard::refused);
            UUID runId = attempt.runId();
            if (runId == null
                    || !job.runId().equals(runId)
                    || !runs.isCurrent(new AgentRunRef(runId, workspace), ReviewRunKind.epoch(attempt.number())))
                throw refused();
            var snapshot = ConfigSnapshot.fromJson(job.configSnapshot(), mapper);
            var model = snapshot.model();
            if (model == null || model.priceSnapshot() == null) throw refused();
            var cap = reviews.budgetUsd(workspace, job.reviewId()).orElseThrow(ScanCallGuard::refused);
            // Every call of the review is in its rows, those of this attempt included; an open or unmeasured one
            // counts at its upper bound.
            var spent = budget.spent(workspace, job.reviewId());
            var assigned = job.input().assignments();
            var pinned = review.practices().stream()
                    .filter(practice -> assigned.stream().anyMatch(id -> id.practiceId() == practice.practiceId()))
                    .findFirst()
                    .orElseThrow(ScanCallGuard::refused);
            var options = pinned.method().models().stream()
                    .filter(bound -> bound.slot().equals("review"))
                    .map(bound -> bound.model())
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElseThrow(ScanCallGuard::refused)
                    .options();
            var context = options.get("contextWindow");
            long maximumInput = context == null ? 0 : context.asLong();
            if (maximumInput <= 0 || body.length > Math.min(gatewayLimits.maxRequestBytes(), maximumInput))
                throw refused();
            var request = mapper.readTree(body);
            if (!ProxyRequestBody.hasTextOnlyInput(request)) throw refused();
            Long output;
            try {
                output = OutputLimit.bound(model.apiProtocol(), route.outputLimit(), request);
            } catch (OutputLimit.Refused unbounded) {
                throw refused(unbounded);
            }
            // The bound that the call's ledger row holds while the call is open or unmeasured.
            BigDecimal next =
                    ProxyCallLedger.costBound(model.priceSnapshot(), new ProxyCallLedger.Bound(body.length, output));
            if (next == null || !spent.priced() || spent.cost().add(next).compareTo(cap) > 0) throw refused();
            if (reviewCalls(job, attempt.number()).getCalls()
                    >= budget.callCap(job.input().assignments().size())) throw refused();
            return Optional.of(new Lease(leases, job.id(), workspace, lease));
        } catch (RuntimeException | Error failure) {
            leases.release(job.id(), workspace, lease);
            throw failure;
        }
    }

    /**
     * An ordinary review's own calls take at most {@link #WORK_MARGIN} times the work that its loop may spend: the model
     * calls, output tokens and input tokens of each assigned practice. The loop holds itself to its budget; this bound
     * holds a caller that does not, so an attempt's cost never rests on its runner alone. Each call already in flight
     * may pass it once.
     */
    private void requireWithinAttemptWork(ReviewJobRepository.ReviewJobCall job, ProxyRouting route) {
        // A row that moved to another attempt counts that attempt's calls; the lease refuses this one's.
        if (job.attempt() != route.attempt().number()) return;
        long practices = job.input().assignments().size();
        var used = reviewCalls(job, route.attempt().number());
        if (used.getCalls() >= WORK_MARGIN * practices * practiceReview.practiceModelCalls()
                || used.getOutputTokens() >= WORK_MARGIN * practices * practiceReview.practiceOutputTokens()
                || used.getInputTokens() >= WORK_MARGIN * practices * practiceReview.practiceInputTokens())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ATTEMPT_WORK_SPENT);
    }

    /**
     * A mentor attempt's call has no review job: it answers the sealed review that its attempt's request names, a
     * person's own or a team's review in this workspace. The workspace's budget and usage rules hold it as they hold the
     * review's own calls: the ledger opens its row only under the workspace's cap ({@link ProxyCallLedger}), and the
     * request policy checks who may call which model. This bound holds the runner: the lease epoch's calls, counted from
     * the same ledger rows, take at most {@link #WORK_MARGIN} times what the runner asks.
     */
    private void requireWithinMentorWork(ProxyRouting route, long workspace) {
        var attempt = route.attempt();
        // A lapsed lease: the ownership check refuses it with its own reason.
        var source = mentorCalls.source(attempt.sourceId(), attempt.number()).orElse(null);
        if (source == null) return;
        @Nullable UUID review;
        @Nullable Long owning;
        int perEpoch;
        switch (source) {
            case MentorCallSources.Source.Personal personal -> {
                review = personal.reviewId();
                owning = personal.workspaceId();
                perEpoch = MENTOR_CALLS_PER_EPOCH;
            }
            case MentorCallSources.Source.Team team -> {
                review = team.reviewId();
                owning = team.workspaceId();
                perEpoch = TEAM_MENTOR_CALLS_PER_EPOCH;
            }
            // This guard does not count a work place's calls: the request policy and the dispatch fence decide them.
            case MentorCallSources.Source.WorkPlace _ -> {
                return;
            }
        }
        if (review == null
                || !Objects.equals(owning, workspace)
                || reviews.find(workspace, review)
                        .filter(found -> found.kind() != ReviewKind.SCAN)
                        .isEmpty()) throw refused();
        if (usage.countAttemptCalls(
                        workspace, UsageSourceType.MENTOR_ATTEMPT.name(), attempt.sourceId(), attempt.number())
                >= (long) WORK_MARGIN * perEpoch)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ATTEMPT_WORK_SPENT);
    }

    /** The attempt's calls on the review's own model: every call it opened, with usage or without. */
    private LlmUsageEventRepository.ReviewCalls reviewCalls(ReviewJobRepository.ReviewJobCall job, int attempt) {
        return usage.countReviewCalls(job.workspaceId(), job.id(), attempt);
    }

    private static ResponseStatusException workTimeOver(@Nullable Throwable cause) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, LlmProxyService.WORK_TIME_OVER, cause);
    }

    private static ResponseStatusException refused() {
        return refused(null);
    }

    private static ResponseStatusException refused(@Nullable Throwable cause) {
        return new ResponseStatusException(
                HttpStatus.PAYMENT_REQUIRED,
                "The scan budget or its frozen execution bounds do not permit this call.",
                cause);
    }

    /** The attempt's scan call lease, which the call releases when it ends. */
    public static final class Lease implements AutoCloseable {
        private final ScanCallLeases leases;
        private final UUID jobId;
        private final long workspaceId;
        private final UUID lease;

        private Lease(ScanCallLeases leases, UUID jobId, long workspaceId, UUID lease) {
            this.leases = leases;
            this.jobId = jobId;
            this.workspaceId = workspaceId;
            this.lease = lease;
        }

        @Override
        public void close() {
            leases.release(jobId, workspaceId, lease);
        }
    }
}
