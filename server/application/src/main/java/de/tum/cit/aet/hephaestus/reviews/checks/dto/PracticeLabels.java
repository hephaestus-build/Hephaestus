package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;

/**
 * The catalog label of each status and reason word that a review response carries as an enum.
 * The enum code stays the contract; the label is the text a client renders when it has no copy for the code.
 */
public final class PracticeLabels {

    private PracticeLabels() {}

    public static LabelDTO reviewStatus(ReviewStatus status) {
        return MentoringCopy.label(MentoringCopy.code("review.status.", status));
    }

    public static LabelDTO reviewOrigin(ReviewOrigin origin) {
        return MentoringCopy.label(MentoringCopy.code("review.origin.", origin));
    }

    public static LabelDTO reviewRequestStatus(ReviewRequestStatus status) {
        return MentoringCopy.label(MentoringCopy.code("review-request.status.", status));
    }

    public static LabelDTO reviewRequestReason(ReviewRequestReason reason) {
        return MentoringCopy.label(MentoringCopy.code("review-request.reason.", reason));
    }

    /** Why the caller cannot ask for a review of this work. */
    public static LabelDTO requestNotAllowed() {
        return MentoringCopy.label("review-context.request-not-allowed");
    }
}
