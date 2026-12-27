package de.tum.cit.aet.hephaestus.mentor.feedback.thread;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackNotSentException;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Carries out one ask to resolve or reopen a thread ({@link FeedbackThreadResolutionAdapter}). Each database step runs
 * in a transaction of its own ({@link FeedbackThreadSteps}), and no transaction is open during a provider call. The
 * writing account is recorded with the write fence, before the write, so the thread event that the write causes is
 * recognized as Hephaestus's own whenever it arrives.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackThreadResolutionService {
    private static final Duration ACTOR_UNKNOWN = Duration.ofMinutes(1);

    private final FeedbackThreadSteps steps;
    private final FeedbackTargetResolver targets;
    private final List<ThreadResolutionWriter> writers;

    ActionResult execute(ActionAttempt attempt, FeedbackThreadResolver.Payload ask) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        var plan = steps.plan(workspaceId, ask);
        if (plan == null) return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        FeedbackTarget target;
        try {
            target = targets.resolveExisting(plan.feedback());
        } catch (FeedbackTargetResolver.TargetUnavailable unavailable) {
            // Removed work ends the thread; work that cannot be read now may be readable again for a later decision.
            steps.stop(
                    workspaceId,
                    ask,
                    unavailable.reason() == FeedbackStopReason.ITEM_GONE
                            ? FeedbackThreadStopReason.GONE
                            : FeedbackThreadStopReason.UNAVAILABLE);
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        }
        var writer = writerFor(target);
        if (writer == null) {
            steps.stop(workspaceId, ask, FeedbackThreadStopReason.UNSUPPORTED);
            return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        }
        if (!plan.resolved() && !writer.reopensThreads()) {
            steps.stop(workspaceId, ask, FeedbackThreadStopReason.WITHDRAWN);
            return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        }
        String actor = writer.actor(target);
        if (actor == null) return new ActionResult.Retry(ACTOR_UNKNOWN);
        var refused = steps.begin(
                workspaceId,
                ask,
                new FeedbackThreadSteps.Writer(target.integration().kind(), writer.reopensThreads(), actor),
                attempt,
                plan.feedback().getDeveloperId());
        if (refused != null) return refused;
        return steps.settle(
                workspaceId, ask, writer.resolveThread(targets.current(target), plan.copy(), plan.resolved(), actor));
    }

    CheckResult check(long workspaceId, FeedbackThreadResolver.Payload ask) {
        var plan = steps.checkPlan(workspaceId, ask);
        // Nothing is left to write, so there is nothing to read. The attempt after the lift plans again.
        if (plan == null) return new CheckResult.Absent();
        try {
            var target = targets.resolveExisting(plan.feedback());
            var writer = writerFor(target);
            Boolean resolved = writer == null ? null : writer.readResolved(target, plan.copy());
            if (resolved == null) return new CheckResult.Unknown();
            return resolved == plan.resolved() ? new CheckResult.Found(null) : new CheckResult.Absent();
        } catch (FeedbackTargetResolver.TargetUnavailable | FeedbackNotSentException unavailable) {
            return new CheckResult.Unknown();
        }
    }

    private @Nullable ThreadResolutionWriter writerFor(FeedbackTarget target) {
        var matching = writers.stream()
                .filter(writer -> writer.kind() == target.integration().kind())
                .toList();
        return matching.size() == 1 ? matching.getFirst() : null;
    }

    void hold(long workspaceId, UUID resolutionId) {
        steps.hold(workspaceId, resolutionId);
    }

    /** Ends the ask of an action that ended without confirming it, whoever ended it. */
    void ended(long workspaceId, FeedbackThreadResolver.Payload ask, ActionState state) {
        if (state == ActionState.DONE) steps.confirmed(workspaceId, ask);
        else steps.failed(workspaceId, ask);
    }
}
