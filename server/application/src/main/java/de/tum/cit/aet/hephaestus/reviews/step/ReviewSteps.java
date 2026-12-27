package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.agentruns.proxy.ProxyAttempt;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy.TeamAiRuleUnreadable;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.Later;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission.May;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Claim;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.NewTry;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.OpenJob;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Try;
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
 * Stores the steps of a running attempt. A later attempt that comes to a step which already succeeded, with the same copy
 * of the work and the same input, gets the stored output and does not do the work again.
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
            ended(kind.name(), ReviewStepStatus.SUCCEEDED, null);
            ended(kind.name(), ReviewStepStatus.INTERRUPTED, null);
            for (var reason : ReviewStepReason.values()) ended(kind.name(), ReviewStepStatus.FAILED, reason);
        }
    }

    /** Why the program cannot go on. {@code review-steps.ts} names the same codes. */
    enum Stop {
        /** The path has a success or an open try with another input. */
        STEP_CHANGED,
        /** A step that this one rests on has no success in this copy of the work. */
        STEP_DEPENDENCY,
        /** The step succeeded, and its contents are gone. */
        STEP_EXPIRED,
        STEP_LIMIT,
        STEP_REFUSED
    }

    record Begin(
            ReviewStepPath path,
            ReviewStepKind kind,
            String workflowDigest,
            String inputDigest,
            List<String> dependsOn,
            @Nullable String loopKey) {}

    /** @param output null when the caller now does the work of the step */
    record Begun(UUID stepId, int tryNumber, @Nullable JsonNode output) {}

    Begun begin(AgentRunFence fence, Begin step) {
        var interrupted = new ArrayList<Counter>();
        var begun = held(fence, job -> begin(fence, job, step, interrupted));
        interrupted.forEach(Counter::increment);
        return begun;
    }

    void succeed(AgentRunFence fence, UUID stepId, JsonNode output) {
        if (!ReviewStepContent.isStorable(output)) throw unstorable(ReviewStepReason.INVALID_OUTPUT);
        String text = json.writeValueAsString(output);
        if (ReviewStepContent.bytes(text) > ReviewStepLimits.OUTPUT_BYTES) throw unstorable(ReviewStepReason.LIMIT);
        String content = json.writeValueAsString(json.createObjectNode().set("output", output));
        finish(fence, stepId, new Finish(ReviewStepStatus.SUCCEEDED, null, CanonicalDigest.sha256Hex(text), content));
    }

    void fail(AgentRunFence fence, UUID stepId, ReviewStepReason reason, @Nullable String error) {
        String shown = ReviewStepContent.error(error);
        String content = shown == null
                ? null
                : json.writeValueAsString(json.createObjectNode().put("error", shown));
        finish(fence, stepId, new Finish(ReviewStepStatus.FAILED, reason, null, content));
    }

    private Begun begin(AgentRunFence fence, OpenJob job, Begin step, List<Counter> interrupted) {
        long workspace = fence.workspaceId();
        requirePlanned(fence, job, step);
        String[] dependsOn = step.dependsOn().stream().distinct().sorted().toArray(String[]::new);
        String input = inputDigest(workspace, job, step, dependsOn);
        var tries = steps.findTries(workspace, job.getId(), step.path().value());

        var success = tries.stream()
                .filter(found -> is(found, ReviewStepStatus.SUCCEEDED)
                        && found.getEvidenceCopyId().equals(job.getEvidenceCopyId()))
                .findFirst();
        if (success.isPresent()) return stored(workspace, success.get(), input);

        for (var open : tries) {
            if (!is(open, ReviewStepStatus.RUNNING)) continue;
            if (isOf(fence, open)) {
                if (!open.getInputDigest().equals(input)) throw stop(HttpStatus.CONFLICT, Stop.STEP_CHANGED);
                return new Begun(open.getId(), open.getTryNumber(), null);
            }
            if (steps.interrupt(workspace, open.getId()) == 1)
                interrupted.add(ended(open.getKind(), ReviewStepStatus.INTERRUPTED, null));
        }

        var stored = steps.storedOf(workspace, job.getId(), job.getEvidenceCopyId());
        if (tries.size() >= ReviewStepLimits.TRIES
                || stored.getSteps() >= ReviewStepLimits.JOB_ROWS
                || stored.getBytes() >= ReviewStepLimits.JOB_BYTES)
            throw stop(HttpStatus.UNPROCESSABLE_CONTENT, Stop.STEP_LIMIT);

        UUID id = UUID.randomUUID();
        int tryNumber = tries.isEmpty() ? 1 : tries.getLast().getTryNumber() + 1;
        String content = step.loopKey() == null
                ? null
                : json.writeValueAsString(json.createObjectNode().put("key", step.loopKey()));
        int inserted = steps.insert(
                workspace,
                claim(fence, job),
                step,
                new NewTry(id, tryNumber, job.getEvidenceCopyId(), input, content),
                dependsOn);
        // Another call of this claim began the path first. The next call finds its try.
        if (inserted == 0) throw busy(null);
        return new Begun(id, tryNumber, null);
    }

    /** Refuses a step that no run of the review can have, and one whose run this claim has not opened. */
    private void requirePlanned(AgentRunFence fence, OpenJob job, Begin step) {
        if (!planned.have(fence.workspaceId(), job.getReviewId(), step)) throw refused();
        if (step.path().parent() == null) return;
        if (steps.findTries(fence.workspaceId(), job.getId(), step.path().root()).stream()
                .noneMatch(root -> is(root, ReviewStepStatus.RUNNING) && isOf(fence, root))) throw refused();
    }

    private static ResponseStatusException refused() {
        return stop(HttpStatus.UNPROCESSABLE_CONTENT, Stop.STEP_REFUSED);
    }

    private static boolean isOf(AgentRunFence fence, Try found) {
        return found.getRunId().equals(fence.runId()) && found.getLeaseEpoch() == fence.epoch();
    }

    /** What the output of a step rests on. Another workflow, input or output of an earlier step gives another digest. */
    private String inputDigest(long workspace, OpenJob job, Begin step, String[] dependsOn) {
        var digest = new CanonicalDigest()
                .add(step.kind().name())
                .add(step.workflowDigest())
                .add(step.inputDigest());
        if (dependsOn.length > 0) {
            var successes = steps.findSuccesses(workspace, job.getId(), job.getEvidenceCopyId(), dependsOn);
            if (successes.size() != dependsOn.length) throw stop(HttpStatus.CONFLICT, Stop.STEP_DEPENDENCY);
            successes.forEach(found -> digest.add(found.getPath()).add(found.getOutputDigest()));
        }
        return digest.hex();
    }

    private Begun stored(long workspace, Try success, String input) {
        if (!success.getInputDigest().equals(input)) throw stop(HttpStatus.CONFLICT, Stop.STEP_CHANGED);
        String output = steps.findOutput(workspace, success.getId())
                .orElseThrow(() -> stop(HttpStatus.CONFLICT, Stop.STEP_EXPIRED));
        return new Begun(success.getId(), success.getTryNumber(), json.readTree(output));
    }

    record Finish(
            ReviewStepStatus status,
            @Nullable ReviewStepReason reason,
            @Nullable String outputDigest,
            @Nullable String content) {
        boolean is(ReviewStepRepository.End end) {
            return status.name().equals(end.getStatus())
                    && Objects.equals(reason == null ? null : reason.name(), end.getReason())
                    && Objects.equals(outputDigest, end.getOutputDigest());
        }
    }

    private void finish(AgentRunFence fence, UUID stepId, Finish finish) {
        long workspace = fence.workspaceId();
        int bytes = ReviewStepContent.bytes(finish.content());
        var counter = held(fence, job -> {
            var claim = claim(fence, job);
            // The answer to the first call of the same end can be lost, so its repetition is no error.
            if (steps.findEnd(workspace, claim, stepId).filter(finish::is).isPresent())
                return Optional.<Counter>empty();
            if (finish.status() == ReviewStepStatus.SUCCEEDED
                    && steps.storedOf(workspace, job.getId(), job.getEvidenceCopyId())
                                            .getBytes()
                                    + bytes
                            > ReviewStepLimits.JOB_BYTES) throw unstorable(ReviewStepReason.LIMIT);
            int changed = steps.finish(workspace, claim, stepId, finish);
            // Two calls of the same end can meet: the second one changes nothing and finds the end of the first.
            var end = steps.findEnd(workspace, claim, stepId)
                    .filter(finish::is)
                    .orElseThrow(() -> stop(HttpStatus.CONFLICT, Stop.STEP_REFUSED));
            return changed == 1
                    ? Optional.of(ended(end.getKind(), finish.status(), finish.reason()))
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
        } catch (TransientDataAccessException | TransactionTimedOutException | TeamAiRuleUnreadable unread) {
            throw busy(unread);
        }
        return written.orElseGet(() -> {
            // Ends the run with its reason, now that this call holds nothing.
            authority.require(fence, AuthorityBoundary.CONTEXT_READ);
            throw busy(null);
        });
    }

    private static boolean is(Try found, ReviewStepStatus status) {
        return status.name().equals(found.getStatus());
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

    private Counter ended(String kind, ReviewStepStatus status, @Nullable ReviewStepReason reason) {
        return Counter.builder(PracticeMetrics.REVIEW_STEPS_ENDED)
                .description("Tries of the steps of review programs that ended")
                .tag("kind", kind.toLowerCase(Locale.ROOT))
                .tag("status", status.name().toLowerCase(Locale.ROOT))
                .tag("reason", PracticeMetrics.constantLabel(reason == null ? null : reason.name()))
                .register(meters);
    }
}
