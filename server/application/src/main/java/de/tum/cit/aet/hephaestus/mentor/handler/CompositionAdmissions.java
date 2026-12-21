package de.tum.cit.aet.hephaestus.mentor.handler;

import static de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.citationAttempt;
import static de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.isAdmitted;

import de.tum.cit.aet.hephaestus.mentor.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.AdmissionRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.PracticeStartResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.SealResultsRequestDTO;
import de.tum.cit.aet.hephaestus.reviews.proxy.dto.StageResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import java.util.ArrayList;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Returns only the results and withholdings of the sealed attempt. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class CompositionAdmissions {
    private final ResultAdmissionService admission;
    private final AdmittedResultQuery proof;
    private final AdmittedResultProjectionService projection;
    /** Starts a practice of the attempt. Reviews decides the start; the admission controller reaches it here. */
    public PracticeStartResponseDTO start(AdmissionIdentity identity, PracticeStartRequestDTO request) {
        return admission.start(identity, request);
    }

    /** Stages one completed practice. Reviews verifies and stages it; the admission controller reaches it here. */
    public StageResponseDTO stage(AdmissionIdentity identity, AdmissionRequestDTO request) {
        return admission.stage(identity, request);
    }

    public AdmissionResponseDTO admit(
            AdmissionIdentity identity, SealResultsRequestDTO request, Runnable beforeAnswer) {
        ReviewJob sealed = admission.seal(identity, request);
        beforeAnswer.run();
        return admittedResponse(sealed);
    }

    public AdmissionResponseDTO admittedResponse(ReviewJob job) {
        if (!isAdmitted(job)) throw new AdmissionConflictException();
        var admitted = proof.forAttempt(job.getWorkspaceId(), job.getReviewId(), job.getId(), citationAttempt(job));
        var results = projection.results(job, admitted);
        var withheld = new ArrayList<AdmissionResponseDTO.Withheld>();
        JsonNode capture = job.getCapture();
        if (capture != null)
            for (var entry : capture.path("withheld")) {
                withheld.add(new AdmissionResponseDTO.Withheld(
                        entry.path("practiceSlug").asString(),
                        entry.path("itemId").asString(),
                        entry.path("reason").asString()));
            }
        return new AdmissionResponseDTO(
                AdmissionResponseDTO.CONTRACT_VERSION,
                job.getReviewId(),
                job.getId(),
                citationAttempt(job),
                Objects.requireNonNull(job.getAdmissionDigest()),
                results,
                withheld);
    }
}
