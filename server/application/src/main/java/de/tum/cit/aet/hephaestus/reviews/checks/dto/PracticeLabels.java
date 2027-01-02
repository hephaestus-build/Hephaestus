package de.tum.cit.aet.hephaestus.reviews.checks.dto;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.UnverifiableReason;
import java.time.Instant;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The catalog label of each status, outcome, severity and reason word that a practice response carries as an enum.
 * The enum code stays the contract; the label is the text a client renders when it has no copy for the code.
 */
public final class PracticeLabels {

    private PracticeLabels() {}

    public static LabelDTO outcome(CheckOutcome outcome) {
        return MentoringCopy.label(MentoringCopy.code("practice.outcome.", outcome));
    }

    public static LabelDTO severity(Severity severity) {
        return MentoringCopy.label(MentoringCopy.code("practice.severity.", severity));
    }

    /**
     * A check whose record exists but whose work cannot be read now says so, and carries the time of the work
     * that it is based on. Every other case is named by the currentness alone.
     */
    public static LabelDTO currentness(
            Currentness currentness, @Nullable UnverifiableReason reason, @Nullable Instant capturedAt) {
        if (currentness != Currentness.UNVERIFIABLE || reason != UnverifiableReason.WORK_UNREADABLE) {
            return MentoringCopy.label(MentoringCopy.code("practice.currentness.", currentness));
        }
        var label = MentoringCopy.label("practice.currentness.cannot-verify-now");
        if (capturedAt == null) return label;
        var time = new LabelDTO.LabelParamDTO("instant", null, capturedAt, null, null);
        return new LabelDTO(label.code(), Map.of("capturedAt", time), label.text());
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
