package de.tum.cit.aet.hephaestus.mentor.proxy;

import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.proxy.GatewayCaller;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.ReadsContext;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.mentor.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultCorrections;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors.Request;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.ResultCheckResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.io.UncheckedIOException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@SandboxRoute
@RestController
@ConditionalOnAgentRuntime
@RequestMapping("/internal/llm")
@ApiResponse(responseCode = "200", description = "The checked answer", useReturnTypeSchema = true)
@ApiResponse(
        responseCode = "422",
        description = "The server refuses the results",
        content = @Content(mediaType = "application/problem+json", schema = @Schema(ref = "Problem")))
public class ResultAdmissionController {
    private final CompositionAdmissions answers;
    private final AttemptCaptureFailures captureFailures;
    private final AttemptServerErrors serverErrors;
    private final AgentRunAuthority authority;
    private final ResultCorrections corrections;

    public ResultAdmissionController(
            CompositionAdmissions answers,
            AttemptCaptureFailures captureFailures,
            AttemptServerErrors serverErrors,
            AgentRunAuthority authority,
            ResultCorrections corrections) {
        this.answers = answers;
        this.corrections = corrections;
        this.captureFailures = captureFailures;
        this.serverErrors = serverErrors;
        this.authority = authority;
    }

    @PostMapping("/start-practice")
    @ReadsContext
    public PracticeStartResponseDTO startPractice(
            @Valid @RequestBody PracticeStartRequestDTO request, Authentication authentication) {
        var identity = attemptOf(authentication);
        return checked(identity, Request.START, () -> answers.start(identity, request));
    }

    @PostMapping("/admit-results")
    @ReadsContext
    public AdmissionResponseDTO admitResults(
            @Valid @RequestBody SealResultsRequestDTO request, Authentication authentication) {
        var identity = attemptOf(authentication);
        // The answer reads the developer's earlier results and feedback: only while the run's authority still holds,
        // and it reaches the sandbox only if it still held once they were read.
        AdmissionResponseDTO admitted;
        try {
            admitted = checked(
                    identity,
                    Request.ADMIT,
                    () -> answers.admit(
                            identity, request, () -> authority.check(fence(identity), AuthorityBoundary.CONTEXT_READ)));
        } catch (AuthorityRefusedException refused) {
            // The read-only recheck refused under the admission's locks: the run ends now that they unwound.
            authority.endRefused(fence(identity), refused);
            throw refused;
        }
        requireAuthority(identity);
        return admitted;
    }

    @PostMapping("/stage-result")
    @ReadsContext
    public StageResponseDTO stageResult(
            @Valid @RequestBody AdmissionRequestDTO request, Authentication authentication) {
        var identity = attemptOf(authentication);
        return checked(identity, Request.STAGE, () -> answers.stage(identity, request));
    }

    /**
     * Checks one result before staging. A follow-up can only use a grant for an unsupported absence claim. The
     * runner keeps its result when a check fails, so a failed check is no error of the attempt.
     */
    @PostMapping("/check-result")
    @ReadsContext
    public ResultCheckResponseDTO checkResult(
            @RequestParam(defaultValue = "false") boolean followUp,
            @Valid @RequestBody AdmissionRequestDTO request,
            Authentication authentication) {
        var identity = attemptOf(authentication);
        return checked(identity, null, () -> corrections.check(identity, request, followUp));
    }

    /** {@code kind} names the request that an unexpected error records on the attempt; null records none. */
    private <T> T checked(
            ResultAdmissionService.AdmissionIdentity identity, @Nullable Request kind, Supplier<T> operation) {
        try {
            return operation.get();
        } catch (AuthorityRefusedException | StaleRunException refused) {
            // A recheck of the run's authority or claim during the request: the run ended or moved on, and it is no
            // server error.
            throw refused;
        } catch (ResultAdmissionService.StaleAttemptException | AdmissionConflictException conflict) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The review attempt or admitted payload changed", conflict);
        } catch (JobDeliveryException refused) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, refused.getMessage(), refused);
        } catch (AttemptFolderBusyException busy) {
            // Infrastructure, never a judgement of the results: the sandbox calls again.
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The evidence folder is not ready on this server", busy);
        } catch (UncheckedIOException unavailable) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The evidence folder is unavailable", unavailable);
        } catch (CheckoutUnverifiedException unverified) {
            // A capture failure, never a judgement of the results: the attempt ends with it as its recorded reason,
            // and the sandbox stops as it does for any attempt that no longer holds its job.
            captureFailures.fail(identity, unverified);
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The review attempt ended: its captured checkout cannot be built", unverified);
        } catch (RuntimeException unexpected) {
            // The sandbox ends the attempt on the server's error and its log is not collected: the attempt keeps
            // which request failed and why, by type. A later error of the attempt replaces it.
            if (kind != null) serverErrors.record(identity, kind, unexpected);
            throw unexpected;
        }
    }

    private void requireAuthority(ResultAdmissionService.AdmissionIdentity identity) {
        authority.require(fence(identity), AuthorityBoundary.CONTEXT_READ);
    }

    private static AgentRunFence fence(ResultAdmissionService.AdmissionIdentity identity) {
        return new AgentRunFence(identity.runId(), identity.workspaceId(), ReviewRunKind.epoch(identity.attempt()));
    }

    /**
     * The attempt that the credential names, once its run's authority holds: each of these routes reads the review's
     * sources, and an attempt token reaches no {@code SandboxRun} resolver, so the route rechecks it here.
     */
    private ResultAdmissionService.AdmissionIdentity attemptOf(Authentication authentication) {
        if (!(authentication.getPrincipal() instanceof GatewayCaller identity) || identity.job() == null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Review job credential required");
        var job = identity.job();
        var attempt = new ResultAdmissionService.AdmissionIdentity(
                job.id(), job.workspaceId(), ReviewRunKind.attempt(job.epoch()), job.runId());
        requireAuthority(attempt);
        return attempt;
    }
}
