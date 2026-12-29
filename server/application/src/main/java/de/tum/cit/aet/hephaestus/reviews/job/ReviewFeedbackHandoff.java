package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.FrozenRunModelCheck;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/** Continues the same run in another sandbox after it saves all measurements. */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class ReviewFeedbackHandoff {
    private final ReviewJobAssignments assignments;
    private final AfterReview feedback;
    private final ReviewRunKind runs;
    private final AgentSandboxes sandboxes;
    private final ReviewSandboxBinding binding;
    private final ReviewMemberAiPolicy memberAi;
    private final FrozenRunModelCheck models;
    private final ReviewEnd end;
    private final ReviewSavedObservations observations;

    public boolean handOn(SandboxRun run, ReviewJob job) {
        var config = job.getConfigSnapshot();
        binding.require(run, config);
        if (ReviewSandboxBinding.feedback(config)) return false;
        var assigned = assignments.load(job);
        if (!assignments.readyToSeal(job, assigned)
                || !feedback.wantsHandoff(new AfterReview.Attempt(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getAttempt(),
                        run.fence().runId()))) return false;
        var pinned = ReviewJob.feedbackModelConfig(config);
        if (pinned == null
                || observations.writerRefusesAi(job)
                || memberAi.route(job, assigned)
                        .filter(route -> models.stillResolvesTo(route, pinned))
                        .isEmpty()) {
            feedback.modelUnavailable(job.getWorkspaceId(), job.getReviewId());
            return false;
        }
        var waiting = (ObjectNode) config.deepCopy();
        waiting.put(ReviewSandboxBinding.FEEDBACK, true);
        job.setConfigSnapshot(waiting);
        end.recordExecution(job);
        if (!runs.requeue(job.getId(), run.fence(), AgentRuns.Charge.FREE, Duration.ZERO, AgentRunHold.SANDBOX_ROOM))
            throw new StaleRunException(run.fence());
        sandboxes.revoke(run.sandbox(), AgentSandboxes.Revocation.CARRIES_SOURCE);
        return true;
    }
}
