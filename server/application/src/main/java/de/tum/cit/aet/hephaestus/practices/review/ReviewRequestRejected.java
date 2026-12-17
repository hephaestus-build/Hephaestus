package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.integration.core.spi.ReviewRequestReason;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** A request stopped before any review rows were written. */
public final class ReviewRequestRejected extends ErrorResponseException {
    private static final long serialVersionUID = 1L;

    public enum Reason {
        REQUEST_CONFLICT,
        REF_UNSUPPORTED,
        VERSION_CHANGED,
        WORKSPACE_INACTIVE,
        SCAN_ACTIVE,
        BUDGET_UNAVAILABLE,
        ITEM_INELIGIBLE,
        MODEL_UNAVAILABLE,
        SOURCE_UNAVAILABLE,
        /** A practice came to read another source while the review was requested; the same request can pass now. */
        PRACTICES_CHANGED,
        /** The workspace already has as many trials queued or running as it may have. */
        TRIAL_ACTIVE,
        /** The review setup is missing, of another workspace, removed or turned off: one answer for each. */
        SETUP_UNAVAILABLE,
        /** The review setup cannot start this review, such as a review of a repository without a budget. */
        SETUP_UNSUPPORTED,
        /** The requester asked for as many reviews in the last hour as one person may. */
        REQUESTER_QUOTA_EXHAUSTED,
        /**
         * The workspace has a ready review model, and the AI choice of a person the review is about (none made, No AI,
         * or a tier ceiling) keeps every one from the work. A retry fails until that person chooses.
         */
        MEMBER_AI_DECLINED;

        public boolean transientReason() {
            return this == BUDGET_UNAVAILABLE
                    || this == MODEL_UNAVAILABLE
                    || this == SOURCE_UNAVAILABLE
                    || this == SCAN_ACTIVE
                    || this == PRACTICES_CHANGED
                    || this == TRIAL_ACTIVE
                    || this == REQUESTER_QUOTA_EXHAUSTED;
        }
    }

    private final Reason reason;
    private final @Nullable ReviewRequestReason eventReason;

    public ReviewRequestRejected(Reason reason, String message) {
        this(reason, message, null);
    }

    public ReviewRequestRejected(Reason reason, String message, @Nullable ReviewRequestReason eventReason) {
        this(reason, message, eventReason, null);
    }

    /** @param cause the failure this rejection settles; it stays out of the problem detail */
    public ReviewRequestRejected(
            Reason reason, String message, @Nullable ReviewRequestReason eventReason, @Nullable Throwable cause) {
        super(status(reason), ProblemDetail.forStatusAndDetail(status(reason), message), cause);
        this.eventReason = eventReason;
        this.reason = reason;
    }

    /**
     * A spent or unverifiable monthly AI budget. The reader cannot tell which cap stopped the review, or
     * whether its spend is unconfirmed, so the detail sends them to the page that says so and offers the fix.
     */
    public static ReviewRequestRejected budgetUnavailable() {
        return new ReviewRequestRejected(
                Reason.BUDGET_UNAVAILABLE,
                "This workspace’s monthly AI budget does not allow another review now. A workspace admin can see why,"
                        + " and how to resume, under AI usage.");
    }

    /**
     * A trial that cannot run this version on this item. The problem's {@code label} code names the cause, and its
     * text gives the next step.
     */
    public static ReviewRequestRejected trialRefused(TrialRefusal refusal) {
        return new ReviewRequestRejected(
                Reason.ITEM_INELIGIBLE,
                ProblemType.TRIAL_REFUSED.labelledProblem(
                        status(Reason.ITEM_INELIGIBLE), "Trial refused", refusal.label()),
                ReviewRequestReason.NO_ACTIVE_PRACTICE);
    }

    private ReviewRequestRejected(Reason reason, ProblemDetail body, ReviewRequestReason eventReason) {
        super(status(reason), body, null);
        this.eventReason = eventReason;
        this.reason = reason;
    }

    private static HttpStatus status(Reason reason) {
        return switch (reason) {
            case REQUEST_CONFLICT, VERSION_CHANGED, WORKSPACE_INACTIVE, SCAN_ACTIVE, PRACTICES_CHANGED, TRIAL_ACTIVE ->
                HttpStatus.CONFLICT;
            case BUDGET_UNAVAILABLE, REQUESTER_QUOTA_EXHAUSTED -> HttpStatus.TOO_MANY_REQUESTS;
            case ITEM_INELIGIBLE, REF_UNSUPPORTED, SETUP_UNSUPPORTED, MEMBER_AI_DECLINED ->
                HttpStatus.UNPROCESSABLE_CONTENT;
            case SETUP_UNAVAILABLE -> HttpStatus.NOT_FOUND;
            case MODEL_UNAVAILABLE, SOURCE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    public @Nullable ReviewRequestReason eventReason() {
        return eventReason;
    }

    public Reason reason() {
        return reason;
    }
}
