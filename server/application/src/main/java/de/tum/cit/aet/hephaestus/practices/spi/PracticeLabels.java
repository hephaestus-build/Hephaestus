package de.tum.cit.aet.hephaestus.practices.spi;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.integration.core.spi.ReviewRequestReason;

/**
 * The catalog label of each status, outcome, severity and reason word that a practice response carries as an enum.
 * The enum code stays the contract; the label is the text a client renders when it has no copy for the code.
 */
public final class PracticeLabels {

    private PracticeLabels() {}

    public static LabelDTO outcome(ResultOutcome outcome) {
        return MentoringCopy.label(MentoringCopy.code("practice.outcome.", outcome));
    }

    public static LabelDTO severity(Severity severity) {
        return MentoringCopy.label(MentoringCopy.code("practice.severity.", severity));
    }

    public static LabelDTO currentness(Currentness currentness) {
        return MentoringCopy.label(MentoringCopy.code("practice.currentness.", currentness));
    }

    public static LabelDTO unverifiableReason(UnverifiableReason reason) {
        return MentoringCopy.label(MentoringCopy.code("practice.unverifiable-reason.", reason));
    }

    public static LabelDTO reviewStatus(ReviewStatus status) {
        return MentoringCopy.label(MentoringCopy.code("review.status.", status));
    }

    public static LabelDTO reviewOrigin(ReviewOrigin origin) {
        return MentoringCopy.label(MentoringCopy.code("review.origin.", origin));
    }

    public static LabelDTO feedbackCopyKind(FeedbackCopyKind kind) {
        return MentoringCopy.label(MentoringCopy.code("feedback.copy-kind.", kind));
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
