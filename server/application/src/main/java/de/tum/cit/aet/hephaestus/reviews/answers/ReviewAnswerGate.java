package de.tum.cit.aet.hephaestus.reviews.answers;

import de.tum.cit.aet.hephaestus.agentruns.context.AttemptFolderBusyException;
import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxRun;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunAuthority;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind;
import de.tum.cit.aet.hephaestus.agentruns.run.StaleRunException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptCaptureFailures;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors;
import de.tum.cit.aet.hephaestus.reviews.job.AttemptServerErrors.Request;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxBinding;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.work.spi.CheckoutUnverifiedException;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityBoundary;
import de.tum.cit.aet.hephaestus.workspaces.authority.AuthorityRefusedException;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import java.io.UncheckedIOException;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Runs a request of a review's sandbox while its attempt may go on, and turns each refusal into the answer it reads. */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
public class ReviewAnswerGate {
    private final ResultAdmissionService admission;
    private final AgentRunAuthority authority;
    private final AttemptCaptureFailures captures;
    private final AttemptServerErrors errors;
    private final ReviewPermission permission;
    private final ReviewSandboxBinding binding;

    // Reads check permission before and after the operation. Writes must hold it until commit.
    void requireReadPhase(SandboxRun run, boolean feedback) {
        binding.require(run, feedback);
    }

    void requirePhase(SandboxRun run, boolean feedback) {
        requireReadPhase(run, feedback);
        requireAuthority(run);
    }

    void requireAuthority(SandboxRun run) {
        authority.check(run.fence(), AuthorityBoundary.CONTEXT_READ);
        switch (permission.askHeld(run.fence().run())) {
            case ReviewPermission.May _ -> {}
            case ReviewPermission.Later later -> {
                if (later.reason() == WaitReason.BUSY)
                    throw new ResponseStatusException(
                            HttpStatus.SERVICE_UNAVAILABLE, "Try again when the review is ready.");
                throw new StaleRunException(run.fence());
            }
            case ReviewPermission.Never _ -> throw new StaleRunException(run.fence());
        }
    }

    <T> @Nullable T checked(
            SandboxRun run, @Nullable Request request, Function<AdmissionIdentity, @Nullable T> operation) {
        if (run.kind() != AgentRunKind.REVIEW) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        AdmissionIdentity identity = null;
        try {
            binding.require(run);
            identity = admission.identity(run.fence());
            var result = operation.apply(identity);
            if (request == null) authority.require(run.fence(), AuthorityBoundary.CONTEXT_READ);
            return result;
        } catch (AuthorityRefusedException refused) {
            authority.endRefused(run.fence(), refused);
            throw refused;
        } catch (ResultAdmissionService.StaleAttemptException | AdmissionConflictException conflict) {
            throw new StaleRunException(run.fence(), conflict);
        } catch (JobDeliveryException refused) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, refused.getMessage(), refused);
        } catch (AttemptFolderBusyException | UncheckedIOException busy) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Try again when the captured work is ready.", busy);
        } catch (PessimisticLockingFailureException held) {
            // Somebody changes a choice that the write must hold. The runner asks again.
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Try again when the review is ready.", held);
        } catch (CheckoutUnverifiedException unverified) {
            if (identity != null) captures.fail(identity, unverified);
            throw new StaleRunException(run.fence(), unverified);
        } catch (StaleRunException | ResponseStatusException ended) {
            throw ended;
        } catch (RuntimeException unexpected) {
            if (request != null && identity != null) errors.record(identity, request, unexpected);
            throw unexpected;
        }
    }
}
