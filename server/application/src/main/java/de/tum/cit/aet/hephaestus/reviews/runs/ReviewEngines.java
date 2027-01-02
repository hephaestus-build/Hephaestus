package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewEngineBuild;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.ReviewMethod;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Records which build of the runtime started a review. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewEngines {
    private static final String BUILD = ReviewEngineBuild.CURRENT.digest();

    private final ReviewPracticeRepository practices;
    private final ReviewWorkflows workflows;

    /**
     * Records the build at the first real start under the parent lock. A later start keeps it.
     */
    void pin(Review review) {
        if (review.getEngineBuild() != null) return;
        review.setEngineBuild(BUILD);
        if (review.getKind() == ReviewKind.ITEM) {
            workflows.builtBy(review.getWorkspaceId(), review.getId(), BUILD);
            return;
        }
        for (var practice : practices.lockAssignments(review.getWorkspaceId(), review.getId())) {
            var method = practice.getMethod();
            if (method != null)
                practice.setMethod(new ReviewMethod(method.epoch(), method.modelDigest(), method.models(), BUILD));
        }
    }
}
