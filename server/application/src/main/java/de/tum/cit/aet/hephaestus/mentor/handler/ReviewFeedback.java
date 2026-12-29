package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.review.admission.JobDeliveryException;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
@ConditionalOnServerRole
class ReviewFeedback implements AfterReview {
    @Override
    public List<Reader> readers(AdmissionIdentity attempt, Runnable requireAuthority) {
        requireAuthority.run();
        return List.of();
    }

    @Override
    public void check(AdmissionIdentity attempt, UUID reader, JsonNode answer, Runnable requireAuthority) {
        requireAuthority.run();
        throw new JobDeliveryException("Choose a reader of this review.");
    }

    @Override
    public void store(AdmissionIdentity attempt, Supplier<Submission> submission, Runnable requireAuthority) {
        requireAuthority.run();
        if (submission.get() instanceof Pieces submitted && !submitted.pieces().isEmpty())
            throw new JobDeliveryException("Choose readers of this review for pieces.");
    }
}
