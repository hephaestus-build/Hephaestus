package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.ErrorResponseException;

/** A request stopped before any review rows were written. */
@NamedInterface(name = "review", propagate = false)
public final class ReviewRequestRejected extends ErrorResponseException {
    private static final long serialVersionUID = 1L;

    @NamedInterface(name = "review", propagate = false)
    public enum Reason {
        REQUEST_CONFLICT,
        VERSION_CHANGED,
        WORKSPACE_INACTIVE,
        BUDGET_UNAVAILABLE,
        ITEM_INELIGIBLE,
        MODEL_UNAVAILABLE,
        /** A practice came to read another source while the review was requested; the same request can pass now. */
        PRACTICES_CHANGED,
        /**
         * An erasure of the workspace's data, or another change that locks the workspace, did not end while the request
         * waited; the same request can pass later.
         */
        ERASURE_RUNNING,
        /** The workspace already has as many trials queued or running as it may have. */
        TRIAL_ACTIVE,
        /** The requester asked for as many reviews in the last hour as one person may. */
        REQUESTER_QUOTA_EXHAUSTED,
        /** The session of the item had as many looks at this revision as it may. Only a new revision gives more. */
        LOOKS_USED,
        /**
         * The workspace has a ready review model, and the AI choice of the person who asks keeps every one from the
         * work. A retry fails until that person changes the choice.
         */
        MEMBER_AI_DECLINED,
        /** The review needs the AI choice of the person who asks, and they have not chosen yet. */
        MEMBER_AI_NOT_CHOSEN;

        public boolean transientReason() {
            return this == BUDGET_UNAVAILABLE
                    || this == MODEL_UNAVAILABLE
                    || this == PRACTICES_CHANGED
                    || this == ERASURE_RUNNING
                    || this == REQUESTER_QUOTA_EXHAUSTED;
        }
    }

    private final Reason reason;
    private final @Nullable ReviewRequestReason eventReason;

    /** A rejection of a reason that is not a refusal of the request: every reason but those that answer 422. */
    public ReviewRequestRejected(Reason reason, String message) {
        this(reason, message, null);
    }

    public ReviewRequestRejected(Reason reason, String message, @Nullable ReviewRequestReason eventReason) {
        this(reason, message, eventReason, null);
    }

    /** @param cause the failure this rejection settles; it stays out of the problem detail */
    ReviewRequestRejected(
            Reason reason, String message, @Nullable ReviewRequestReason eventReason, @Nullable Throwable cause) {
        super(status(untyped(reason)), ProblemDetail.forStatusAndDetail(status(reason), message), cause);
        this.eventReason = eventReason;
        this.reason = reason;
    }

    /** A refusal of the request (422). The problem's {@code label} code names the refusal. */
    public ReviewRequestRejected(Reason reason, ReviewRefusal refusal) {
        this(reason, refusal, null);
    }

    public ReviewRequestRejected(Reason reason, ReviewRefusal refusal, @Nullable ReviewRequestReason eventReason) {
        this(reason, refusal, eventReason, null);
    }

    /** @param cause the failure this refusal settles; it stays out of the problem detail */
    public ReviewRequestRejected(
            Reason reason,
            ReviewRefusal refusal,
            @Nullable ReviewRequestReason eventReason,
            @Nullable Throwable cause) {
        this(
                reason,
                ProblemType.REVIEW_REFUSED.labelledProblem(status(typed(reason)), "Review refused", refusal.label()),
                eventReason,
                cause);
    }

    /**
     * A spent or unverifiable monthly AI budget. The reader cannot tell which cap stopped the review, or
     * whether its spend is unconfirmed, so the detail sends them to the page that says so and offers the fix.
     */
    public static ReviewRequestRejected budgetUnavailable() {
        return new ReviewRequestRejected(
                Reason.BUDGET_UNAVAILABLE,
                "This workspace’s monthly AI budget does not allow another review now. A workspace admin can see why,"
                        + " and how to resume, under AI models → Usage and budget.");
    }

    static ReviewRequestRejected held(ReviewRequestReason reason) {
        return new ReviewRequestRejected(
                Reason.ITEM_INELIGIBLE,
                reason == ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN
                        ? ReviewRefusal.COMMIT_AUTHOR_UNKNOWN
                        : ReviewRefusal.COMMITS_UNREADABLE,
                reason);
    }

    static ReviewRequestRejected modelUnavailable() {
        return modelUnavailable(null);
    }

    /** @param cause the failure this rejection settles; it stays out of the problem detail */
    static ReviewRequestRejected modelUnavailable(@Nullable Throwable cause) {
        return new ReviewRequestRejected(Reason.MODEL_UNAVAILABLE, "The review model is unavailable.", null, cause);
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
                ReviewRequestReason.NO_ACTIVE_PRACTICE,
                null);
    }

    private ReviewRequestRejected(
            Reason reason, ProblemDetail body, @Nullable ReviewRequestReason eventReason, @Nullable Throwable cause) {
        super(status(reason), body, cause);
        this.eventReason = eventReason;
        this.reason = reason;
    }

    /** Every refusal of the request names its {@link ReviewRefusal}, so a client never reads a 422 without a code. */
    private static Reason untyped(Reason reason) {
        if (status(reason) == HttpStatus.UNPROCESSABLE_CONTENT)
            throw new IllegalArgumentException("A refusal of the request names its ReviewRefusal: " + reason);
        return reason;
    }

    private static Reason typed(Reason reason) {
        if (status(reason) != HttpStatus.UNPROCESSABLE_CONTENT)
            throw new IllegalArgumentException("Only a refusal of the request names a ReviewRefusal: " + reason);
        return reason;
    }

    private static HttpStatus status(Reason reason) {
        return switch (reason) {
            case REQUEST_CONFLICT, VERSION_CHANGED, WORKSPACE_INACTIVE, PRACTICES_CHANGED, ERASURE_RUNNING ->
                HttpStatus.CONFLICT;
            case BUDGET_UNAVAILABLE, TRIAL_ACTIVE, REQUESTER_QUOTA_EXHAUSTED, LOOKS_USED ->
                HttpStatus.TOO_MANY_REQUESTS;
            case ITEM_INELIGIBLE, MEMBER_AI_DECLINED, MEMBER_AI_NOT_CHOSEN -> HttpStatus.UNPROCESSABLE_CONTENT;
            case MODEL_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    public @Nullable ReviewRequestReason eventReason() {
        return eventReason;
    }

    public Reason reason() {
        return reason;
    }
}
