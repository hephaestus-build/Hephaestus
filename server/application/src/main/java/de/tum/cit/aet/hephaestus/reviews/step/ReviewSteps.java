package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy.BoardSwitchUnreadable;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Claim;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Found;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.OpenJob;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores the steps of a running attempt, one row for each place of the program. A later attempt that comes to a model step
 * which already succeeded, with the same copy of the work and the same input, gets the stored output and does not pay
 * again. Every other step starts again.
 *
 * <p>Each write asks {@link ReviewPermission} in its own transaction, as a model call does: an erasure, a pause or a
 * cancel comes first and refuses the write, or it comes after the write and sees it. The locks: the run, then what
 * {@link ReviewPermission#askHeld} takes without waiting, then the step, where only another call of the same path is
 * waited for.
 */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
class ReviewSteps {
    /** How long one write may hold its rows and its connection. */
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(5);

    private static final int LOST_CALLS = 2;

    private final ReviewStepRepository steps;
    private final PlannedRuns planned;
    private final AgentRuns runs;
    private final AgentRunAuthority authority;
    private final ReviewPermission permission;
    private final OwnerScope owners;
    private final JsonMapper json;
    private final MeterRegistry meters;
    private final TransactionTemplate writes;

    ReviewSteps(
            ReviewStepRepository steps,
            PlannedRuns planned,
            AgentRuns runs,
            AgentRunAuthority authority,
            ReviewPermission permission,
            OwnerScope owners,
            JsonMapper json,
            MeterRegistry meters,
            PlatformTransactionManager manager) {
        this.steps = steps;
        this.planned = planned;
        this.runs = runs;
        this.authority = authority;
        this.permission = permission;
        this.owners = owners;
        this.json = json;
        this.meters = meters;
        this.writes = new TransactionTemplate(manager);
        this.writes.setTimeout((int) WRITE_TIMEOUT.toSeconds());
        // Every series exists before the first step ends, so an increase shows it.
        for (var kind : ReviewStepKind.values()) {
            ended(kind.name(), State.SUCCEEDED, null);
            ended(kind.name(), State.INTERRUPTED, null);
            for (var reason : ReviewStepReason.values()) ended(kind.name(), State.FAILED, reason);
        }
    }

    /** Why the program cannot go on. {@code review-steps.ts} names the same codes. */
    enum Stop {
        STEP_LIMIT,
        STEP_REFUSED
    }

    record Begin(
            ReviewStepPath path,
            ReviewStepKind kind,
            String workflowDigest,
            String inputDigest,
            @Nullable String loopKey) {}

    /** @param output null when the caller now does the work of the step */
    record Begun(UUID stepId, @Nullable JsonNode output) {}

    Begun begin(AgentRunFence fence, Begin step) {
        var counters = new ArrayList<Counter>();
        var begun = held(fence, job -> begin(fence, job, step, counters));
        counters.forEach(Counter::increment);
        // Commit the end of the step before reporting the refusal.
        return begun.orElseThrow(() -> unstorable(ReviewStepReason.CALL_UNKNOWN));
    }

    void succeed(AgentRunFence fence, UUID stepId, JsonNode output) {
        if (!ReviewStepContent.isStorable(output)) throw unstorable(ReviewStepReason.INVALID_OUTPUT);
        String text = json.writeValueAsString(output);
        if (ReviewStepContent.bytes(text) > ReviewStepLimits.OUTPUT_BYTES) throw unstorable(ReviewStepReason.LIMIT);
        String content = json.writeValueAsString(json.createObjectNode().set("output", output));
        finish(fence, stepId, new Finish(ReviewStepStatus.SUCCEEDED, null, content));
    }

    void fail(AgentRunFence fence, UUID stepId, ReviewStepReason reason, @Nullable String error) {
        if (reason == ReviewStepReason.CALL_UNKNOWN) throw refused();
        String shown = ReviewStepContent.error(error);
        String content = shown == null
                ? null
                : json.writeValueAsString(json.createObjectNode().put("error", shown));
        finish(fence, stepId, new Finish(ReviewStepStatus.FAILED, reason, content));
    }

    private Optional<Begun> begin(AgentRunFence fence, OpenJob job, Begin step, List<Counter> counters) {
        long workspace = fence.workspaceId();
        var claim = claim(fence, job);
        requirePlanned(workspace, claim, job, step);
        var found = steps.lockStep(workspace, job.getId(), step.path().value()).orElse(null);
        boolean sameCopy = found != null && found.getEvidenceCopyId().equals(job.getEvidenceCopyId());
        if (found != null) {
            boolean sameWork = sameCopy
                    && found.getKind().equals(step.kind().name())
                    && found.getWorkflowDigest().equals(step.workflowDigest())
                    && found.getInputDigest().equals(step.inputDigest());
            if (sameWork && step.kind() == ReviewStepKind.AGENT) {
                var output = steps.findOutput(workspace, found.getId());
                if (output.isPresent()) return Optional.of(new Begun(found.getId(), json.readTree(output.get())));
            }
            if (found.getRunId().equals(claim.runId()) && found.getLeaseEpoch() == claim.epoch()) {
                // A late copy of an earlier call must not take away the end of the step.
                if (!sameWork) throw refused();
                return Optional.of(new Begun(found.getId(), null));
            }
            if (sameCopy && isLostForGood(workspace, found, counters)) return Optional.empty();
            if (found.getStatus().equals(ReviewStepStatus.RUNNING.name()))
                counters.add(ended(found.getKind(), State.INTERRUPTED, null));
        }

        if (!sameCopy
                && steps.storedOf(workspace, job.getId(), job.getEvidenceCopyId())
                                .getSteps()
                        >= ReviewStepLimits.JOB_ROWS) throw stop(HttpStatus.UNPROCESSABLE_CONTENT, Stop.STEP_LIMIT);
        UUID id = found == null ? UUID.randomUUID() : found.getId();
        String key = step.loopKey() == null
                ? null
                : json.writeValueAsString(json.createObjectNode().put("key", step.loopKey()));
        // Another call of this claim began a new path first. The next call finds its step.
        if (steps.start(workspace, claim, step, id, job.getEvidenceCopyId(), key) == 0) throw busy(null);
        return Optional.of(new Begun(id, null));
    }

    /** Refuses a step that no run of the review can have, and one whose run this claim has not opened. */
    private void requirePlanned(long workspace, Claim claim, OpenJob job, Begin step) {
        if (!planned.have(workspace, job.getReviewId(), step)) throw refused();
        if (step.path().parent() != null
                && !steps.isOpen(workspace, claim, step.path().root())) throw refused();
    }

    private static ResponseStatusException refused() {
        return stop(HttpStatus.UNPROCESSABLE_CONTENT, Stop.STEP_REFUSED);
    }

    /**
     * The second claim that lost the step with a call that has no measurement ends it for this copy of the work, whatever
     * its input.
     */
    private boolean isLostForGood(long workspace, Found found, List<Counter> counters) {
        if (found.getLostCalls() == LOST_CALLS) return true;
        if (steps.countLostCall(workspace, found.getId()) == 0 || found.getLostCalls() + 1 < LOST_CALLS) return false;
        counters.add(ended(found.getKind(), State.FAILED, ReviewStepReason.CALL_UNKNOWN));
        return true;
    }

    record Finish(
            ReviewStepStatus status,
            @Nullable ReviewStepReason reason,
            @Nullable String content) {}

    private void finish(AgentRunFence fence, UUID stepId, Finish finish) {
        long workspace = fence.workspaceId();
        int bytes = ReviewStepContent.bytes(finish.content());
        var counter = held(fence, job -> {
            var claim = claim(fence, job);
            // The answer to the first call of the same end can be lost, so its repetition is no error.
            if (steps.findEnded(workspace, claim, stepId, finish).isPresent()) return Optional.<Counter>empty();
            if (finish.status() == ReviewStepStatus.SUCCEEDED
                    && steps.storedOf(workspace, job.getId(), job.getEvidenceCopyId())
                                            .getBytes()
                                    + bytes
                            > ReviewStepLimits.JOB_BYTES) throw unstorable(ReviewStepReason.LIMIT);
            int changed = steps.finish(workspace, claim, stepId, finish);
            // Two calls of the same end can meet: the second one changes nothing and finds the end of the first.
            var kind = steps.findEnded(workspace, claim, stepId, finish)
                    .orElseThrow(() -> stop(HttpStatus.CONFLICT, Stop.STEP_REFUSED));
            return changed == 1
                    ? Optional.of(ended(kind, State.valueOf(finish.status().name()), finish.reason()))
                    : Optional.<Counter>empty();
        });
        counter.ifPresent(Counter::increment);
    }

    private static Claim claim(AgentRunFence fence, OpenJob job) {
        return new Claim(job.getId(), fence.runId(), fence.epoch());
    }

    /** Runs {@code write} while the claim holds the run, the review may go on and the job takes steps. */
    private <T> T held(AgentRunFence fence, Function<OpenJob, T> write) {
        Optional<T> written;
        try {
            written = Objects.requireNonNull(writes.execute(status -> {
                runs.requireCurrent(fence);
                switch (permission.askHeld(new AgentRunRef(fence.runId(), fence.workspaceId()))) {
                    case May _ -> {}
                    case Later(var reason) when reason == WaitReason.BUSY -> throw busy(null);
                    default -> {
                        return Optional.empty();
                    }
                }
                owners.ofWorkspaceJob(fence.workspaceId());
                var job = steps.findOpenJob(fence.workspaceId(), fence.runId(), ReviewRunKind.attempt(fence.epoch()))
                        .orElseThrow(
                                () -> new ResponseStatusException(HttpStatus.CONFLICT, ProxyAttempt.ATTEMPT_ENDED));
                return Optional.of(write.apply(job));
            }));
        } catch (TransientDataAccessException | TransactionTimedOutException | BoardSwitchUnreadable unread) {
            throw busy(unread);
        }
        return written.orElseGet(() -> {
            // Ends the run with its reason, now that this call holds nothing.
            authority.require(fence, AuthorityBoundary.CONTEXT_READ);
            throw busy(null);
        });
    }

    private static ResponseStatusException stop(HttpStatus status, Stop code) {
        return new ResponseStatusException(status, code.name());
    }

    /** The step ends as failed for this reason: the program may go on. */
    private static ResponseStatusException unstorable(ReviewStepReason reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason.name());
    }

    /** The program sends the same call again. */
    private static ResponseStatusException busy(@Nullable Throwable cause) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CONTEXT_BUSY", cause);
    }

    private Counter ended(String kind, State status, @Nullable ReviewStepReason reason) {
        return Counter.builder(PracticeMetrics.REVIEW_STEPS_ENDED)
                .description("Steps of review programs that ended, once for each attempt that ran them")
                .tag("kind", kind.toLowerCase(Locale.ROOT))
                .tag("status", status.name().toLowerCase(Locale.ROOT))
                .tag("reason", PracticeMetrics.constantLabel(reason == null ? null : reason.name()))
                .register(meters);
    }
}
