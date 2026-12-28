package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.context.ReviewAttemptCustody;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors.Request;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import jakarta.validation.Valid;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@SandboxRoute
@RestController
@ConditionalOnAgentRuntime
@Profile("!specs & !cds-training")
@RequestMapping("/internal/agent/runs/{runId}/review")
@PreAuthorize("isAuthenticated()")
@RequiredArgsConstructor
public class ReviewAnswersController {
    private final ReviewAnswers answers;
    private final ResultAdmissionService admission;
    private final AgentRunAuthority authority;
    private final AttemptCaptureFailures captures;
    private final AttemptServerErrors errors;
    private final ReviewRunKind runs;
    private final ReviewAttemptCustody custody;
    private final ReviewPermission permission;

    @PostMapping("/evidence")
    @ReadsContext
    public List<Answer.CheckedEvidence> evidence(SandboxRun run, @Valid @RequestBody Answer.EvidenceRequest request) {
        return Objects.requireNonNull(checked(run, null, identity -> answers.evidence(identity, request)));
    }

    @PostMapping("/results/check")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void check(SandboxRun run, @Valid @RequestBody Answer.Check request) {
        var refused = checked(run, null, identity -> answers.check(identity, request));
        if (refused != null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, refused);
    }

    @PutMapping("/results/{practice}")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void save(SandboxRun run, @PathVariable String practice, @RequestBody JsonNode request) {
        checked(run, Request.STAGE, identity -> {
            answers.save(identity, practice, request, () -> requireAuthority(run));
            return null;
        });
    }

    @PostMapping("/end")
    @ReadsContext
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(SandboxRun run) {
        checked(run, Request.ADMIT, identity -> {
            answers.end(identity, () -> requireAuthority(run), job -> runs.completeAnswers(job, run.fence()));
            custody.release(identity);
            return null;
        });
    }

    private void requireAuthority(SandboxRun run) {
        authority.check(run.fence(), AuthorityBoundary.CONTEXT_READ);
        switch (permission.askHeld(run.fence().run())) {
            case ReviewPermission.May _ -> {}
            case ReviewPermission.Later(var reason) -> {
                if (reason == WaitReason.BUSY)
                    throw new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE, "Try again when the review is ready.");
                throw new StaleRunException(run.fence());
            }
            case ReviewPermission.Never _ -> throw new StaleRunException(run.fence());
        }
    }

    private <T> @Nullable T checked(
            SandboxRun run, @Nullable Request request, Function<AdmissionIdentity, @Nullable T> operation) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        AdmissionIdentity identity = null;
        try {
            identity = admission.identity(run.fence());
            var result = operation.apply(identity);
            if (request == null) authority.require(run.fence(), AuthorityBoundary.CONTEXT_READ);
            return result;
        } catch (AuthorityRefusedException refused) {
            authority.endRefused(run.fence(), refused);
            throw refused;
        } catch (ResultAdmissionService.StaleAttemptException | AdmissionConflictException conflict) {
            throw new StaleRunException(run.fence());
        } catch (JobDeliveryException refused) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, refused.getMessage());
        } catch (AttemptFolderBusyException | UncheckedIOException busy) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Try again when the captured work is ready.");
        } catch (CheckoutUnverifiedException unverified) {
            if (identity != null) captures.fail(identity, unverified);
            throw new StaleRunException(run.fence());
        } catch (StaleRunException | ResponseStatusException ended) {
            throw ended;
        } catch (RuntimeException unexpected) {
            if (request != null && identity != null) errors.record(identity, request, unexpected);
            throw unexpected;
        }
    }
}
