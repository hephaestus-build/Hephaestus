package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Binds the physical sandbox and its one phase to the review claim. */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class ReviewSandboxBinding {
    static final String SANDBOX = "reviewSandbox";
    static final String FEEDBACK = "feedbackOnly";
    private final ReviewJobRepository jobs;
    private final ReviewJobAssignments assignments;
    private final AgentSandboxes sandboxes;
    private final AfterReview feedback;

    void bind(AgentSandboxes.LiveSandbox sandbox, ReviewJob job) {
        var config = (ObjectNode) job.getConfigSnapshot().deepCopy();
        config.put(SANDBOX, sandbox.id().toString());
        var stop = config.path(ReviewJob.MEASUREMENT_STOP).asString("");
        boolean ready = assignments.readyToSeal(job, assignments.load(job));
        if (ready && ReviewStopReason.MODEL_UNAVAILABLE.name().equals(stop) && feedback.wantsHandoff(job))
            feedback.modelUnavailable(job);
        config.put(FEEDBACK, ready && stop.isEmpty());
        job.setConfigSnapshot(config);
        jobs.saveAndFlush(job);
        // A claim marks the sandbox before it can serve work, even if it never sends the archive.
        if (!sandboxes.hold(sandbox, true)) throw new IllegalStateException("The review sandbox is no longer live");
    }

    public void require(SandboxRun run) {
        claim(run);
    }

    public void require(SandboxRun run, boolean feedback) {
        if (feedback(claim(run)) != feedback) throw new StaleRunException(run.fence());
    }

    private JsonNode claim(SandboxRun run) {
        var claim = jobs.findCallByRun(run.fence().runId(), run.fence().workspaceId())
                .filter(job -> job.isHeldBy(
                        run.fence().runId(), ReviewRunKind.attempt(run.fence().epoch())))
                .orElseThrow(() -> new StaleRunException(run.fence()));
        var config = claim.configSnapshot();
        require(run, config);
        return config;
    }

    void require(SandboxRun run, JsonNode config) {
        if (!config.path(SANDBOX).asString("").equals(run.sandbox().id().toString()))
            throw new StaleRunException(run.fence());
    }

    public static @Nullable JsonNode activeModelConfig(JsonNode config) {
        if (feedback(config)) return ReviewJob.feedbackModelConfig(config);
        return ReviewJob.withoutModel(config) ? null : config;
    }

    public static boolean feedback(JsonNode config) {
        return config.path(FEEDBACK).asBoolean(false);
    }
}
