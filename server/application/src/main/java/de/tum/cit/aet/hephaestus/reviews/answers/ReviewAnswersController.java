package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors.Request;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewEnd;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewFeedbackHandoff;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

@SandboxRoute
@RestController
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
@RequestMapping("/internal/agent/runs/{runId}/review")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class ReviewAnswersController {
    private final ReviewAnswerGate gate;
    private final ReviewAnswers answers;
    private final ReviewEnd ending;
    private final ReviewAttemptCustody custody;
    private final ReviewFeedbackHandoff handoff;

    @PostMapping("/evidence")
    @ReadsContext
    public List<Answer.CheckedEvidence> evidence(SandboxRun run, @Valid @RequestBody Answer.EvidenceRequest request) {
        return Objects.requireNonNull(gate.checked(run, null, identity -> {
            gate.requireReadPhase(run, false);
            return answers.evidence(identity, request);
        }));
    }

    @PutMapping("/results/{practice}")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(SandboxRun run, @PathVariable String practice, @RequestBody JsonNode request) {
        gate.checked(run, Request.SAVE, identity -> {
            answers.save(identity, practice, request, () -> gate.requirePhase(run, false));
            return null;
        });
    }

    @PostMapping("/end")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(SandboxRun run) {
        gate.checked(run, Request.ADMIT, identity -> {
            answers.end(identity, () -> gate.requireAuthority(run), job -> handoff.handOn(run, job), job -> {
                ending.recordExecution(job);
                ending.complete(job, run.fence());
            });
            custody.release(identity);
            return null;
        });
    }
}
