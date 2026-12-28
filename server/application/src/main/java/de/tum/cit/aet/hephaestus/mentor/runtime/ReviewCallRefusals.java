package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/** Ends the board's attempt on a final refusal. A passing refusal leaves it for a later claim. */
public final class ReviewCallRefusals {
    private static final Logger log = LoggerFactory.getLogger(ReviewCallRefusals.class);

    /** Ends that a person's own choice or the work's lifecycle causes: the line is information, not a warning. */
    private static final Set<MentorAttempt.EndReason> EXPECTED_ENDS =
            Set.of(MentorAttempt.EndReason.CONSENT_CHANGED, MentorAttempt.EndReason.AUTHORIZATION_CHANGED);

    /**
     * The mentor call guard's gateway reason. The attempt stores it as a changed authorization, but its counter value
     * stays apart and its line is a warning: a defect in the guard looks the same as work that was removed.
     */
    static final String GUARD_REFUSAL = "REVIEW_UNAVAILABLE";

    /** Counted only, without a log line. */
    private static final String ONLY_COUNTED = "INPUTS_GONE";

    private final MentorCounts counts;

    public ReviewCallRefusals(MentorCounts counts) {
        this.counts = counts;
    }

    /**
     * A refusal that a later claim would meet again ends the attempt now through {@code commit}, as R2 § 2.3 maps the
     * refusal, so the request settles with its reason on this claim. A passing one commits nothing.
     *
     * @return what the commit did, or null for a passing refusal
     */
    public @Nullable CommitResult end(
            ReviewModelCalls.Call call,
            ReviewModelCalls.Answer.Refused answer,
            Function<Outcome, CommitResult> commit) {
        String reason = answer.reason();
        @Nullable Refusal refusal = answer.ended() ? refusal(reason) : null;
        counts.increment(count(reason, refusal));
        // Counted at the call, not at the request's end: the request can wait out the outage for hours.
        if (outage(answer)) counts.increment(MentorCount.PROVIDER_UNAVAILABLE_BOARD);
        @Nullable CommitResult result = refusal == null ? null : commit.apply(new Outcome.Failed(refusal));
        // The line names what the commit stored, not what it was asked to store: a lost attempt stores nothing.
        MentorAttempt.@Nullable EndReason end = end(result);
        log(
                call,
                reason,
                end,
                end == null || (EXPECTED_ENDS.contains(end) && !GUARD_REFUSAL.equals(reason)),
                refusal == null
                        ? "The mentor's review call was refused for a passing reason, which ends no attempt"
                        : end == null
                                ? "The mentor's review call was refused, and the commit stored nothing"
                                : "The mentor's review call was refused; the attempt and its request ended");
        return result;
    }

    /**
     * Whether the provider failed the call: no connection, no answer, HTTP 408, 429 or 5xx, or a pause of the connection
     * after such failures. The gateway names most of its own refusals by their rule, not by a status. A connection that
     * it cannot use, such as one with an invalid address, and a lost capacity lease have the status of a failed
     * provider.
     */
    private static boolean outage(ReviewModelCalls.Answer.Refused answer) {
        return !answer.ended()
                && (answer.reason().startsWith("STATUS_") || answer.reason().equals("NO_ANSWER"));
    }

    private static MentorAttempt.@Nullable EndReason end(@Nullable CommitResult result) {
        return result instanceof CommitResult.Settled settled ? settled.end() : null;
    }

    /** What a person chose about AI is private to them, so a line that names the review reads as for other authority. */
    private static String shownToStaff(MentorAttempt.@Nullable EndReason end) {
        if (end == null) return "NONE";
        return (end == MentorAttempt.EndReason.CONSENT_CHANGED ? MentorAttempt.EndReason.AUTHORIZATION_CHANGED : end)
                .name();
    }

    private static void log(
            ReviewModelCalls.Call call,
            String reason,
            MentorAttempt.@Nullable EndReason end,
            boolean expected,
            String message) {
        if (ONLY_COUNTED.equals(reason)) return;
        log.atLevel(expected ? Level.INFO : Level.WARN)
                .addKeyValue("event.name", "mentor.review.call_refused")
                .addKeyValue("workspace.id", call.review().workspaceId())
                .addKeyValue("review.id", call.review().reviewId())
                .addKeyValue("mentor.attempt.id", call.attemptId())
                .addKeyValue("mentor.attempt.epoch", call.leaseEpoch())
                .addKeyValue("mentor.call.reason", reason)
                .addKeyValue("mentor.attempt.end_reason", shownToStaff(end))
                .log(message);
    }

    /** The board's AI choice belongs to the workspace. */
    private static Refusal refusal(String reason) {
        return "AI_CHOICE".equals(reason) ? Refusal.NOT_ADMITTED : Refusal.ofCall(reason);
    }

    /** The series of a refusal. {@link Refusal#ofCall} gives no other refusal than the ones that have one. */
    private static MentorCount count(String reason, @Nullable Refusal refusal) {
        if (refusal == null) return MentorCount.REVIEW_CALL_REFUSED_PASSING;
        if (GUARD_REFUSAL.equals(reason)) return MentorCount.REVIEW_CALL_REFUSED_REVIEW_UNAVAILABLE;
        return switch (refusal) {
            case CONSENT_CHANGED -> MentorCount.REVIEW_CALL_REFUSED_CONSENT_CHANGED;
            case AUTHORIZATION_CHANGED -> MentorCount.REVIEW_CALL_REFUSED_AUTHORIZATION_CHANGED;
            case NOT_ADMITTED -> MentorCount.REVIEW_CALL_REFUSED_NOT_ADMITTED;
            case LIMITS_CHANGED -> MentorCount.REVIEW_CALL_REFUSED_LIMITS_CHANGED;
            case STALE_ATTEMPT -> MentorCount.REVIEW_CALL_REFUSED_STALE_ATTEMPT;
            case PROVIDER_REFUSED -> MentorCount.REVIEW_CALL_REFUSED_PROVIDER_REFUSED;
            case PERSON_UNAVAILABLE, OPERATOR_STOPPED, UNBOUNDED, CAPACITY, ANSWER_INVALID, BASIS_CHANGED ->
                throw new IllegalArgumentException("A review call has no refusal " + refusal.name());
        };
    }
}
