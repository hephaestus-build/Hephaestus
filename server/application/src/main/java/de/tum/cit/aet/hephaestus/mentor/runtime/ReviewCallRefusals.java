package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * Ends the attempt of a review call that the model gateway refused, in the same way for a person, a work place and a
 * team. Each refusal is counted by what it became, and its log line names the gateway's reason, except for
 * {@link #ONLY_COUNTED}. It also records the last answer of a session that the check refused.
 */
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

    /** Counted only for a person. For a work place or a team it says that the workspace no longer allows the model. */
    private static final String ONLY_COUNTED_FOR_A_PERSON = "AI_CHOICE";

    /** Passing reasons of a call that the provider can bill. */
    private static final Set<String> PAID = Set.of("NO_ANSWER", "RESPONSE_UNREADABLE", "RESPONSE_TOO_LARGE");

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
        @Nullable Refusal refusal = answer.ended() ? refusal(call.scope(), reason) : null;
        counts.increment(count(reason, refusal));
        // Counted at the call, not at the request's end: the request can wait out the outage for hours.
        if (outage(answer)) counts.increment(unavailable(call.scope()));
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
                                ? result instanceof CommitResult.WorkKept
                                        ? "The mentor's review call was refused; the practice page is still decided"
                                        : "The mentor's review call was refused, and the commit stored nothing"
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

    /**
     * Whether a passing refusal cost nothing. The provider can bill an unusable answer, and also a call that reached it
     * and got no answer.
     */
    static boolean unpaid(ReviewModelCalls.Answer.Refused answer) {
        return !answer.ended() && !PAID.contains(answer.reason());
    }

    /**
     * A final refusal of the practice page's call that leaves the work ({@link #leavesTheWork}): {@code commit} ends the
     * attempt with the refusal as the page's outcome, beside the stored work.
     */
    CommitResult page(
            ReviewModelCalls.Call call,
            ReviewModelCalls.Answer.Refused answer,
            Function<ReviewOutcome, CommitResult> commit) {
        var page = outcome(answer);
        counts.increment(pageCount(page));
        if (outage(answer)) counts.increment(unavailable(call.scope()));
        var result = commit.apply(page);
        MentorAttempt.@Nullable EndReason end = end(result);
        log(
                call,
                answer.reason(),
                end,
                end == null || !answer.ended(),
                end == null
                        ? "The mentor's practice-page call was refused, and the commit stored nothing"
                        : "The mentor's practice-page call was refused; the attempt ended without practice-page"
                                + " feedback");
        return result;
    }

    /**
     * Whether a later claim can make the page's call that this one could not, beside the stored work: the answer was not
     * usable, or the page had only the time that the work's calls left of the lease.
     */
    static boolean later(ReviewModelCalls.Answer.Refused answer) {
        return !answer.ended() || answer.reason().equals("WORK_TIME");
    }

    /**
     * Whether the provider refused what this one call sent, so the person's practice page can still be asked for. Any
     * other client error, such as a revoked key, would meet the page's call too.
     */
    static boolean onlyThisCall(ReviewModelCalls.Answer.Refused answer) {
        return answer.reason().equals("STATUS_413") || answer.reason().equals("STATUS_400");
    }

    /**
     * Whether a refusal of the page's call concerns that call alone, so it is the page's outcome: the budget, the call
     * bound, the time or what the provider answered. A refusal of the person's AI choice, authority or route,
     * or a lost lease, is about the whole attempt.
     */
    static boolean leavesTheWork(ReviewScope scope, ReviewModelCalls.Answer.Refused answer) {
        return !answer.ended()
                || switch (refusal(scope, answer.reason())) {
                    case LIMITS_CHANGED, PROVIDER_REFUSED -> true;
                    // The page's time ends before the lease does; the fence's own refusal is a lost lease.
                    case STALE_ATTEMPT -> answer.reason().equals("WORK_TIME");
                    default -> false;
                };
    }

    /**
     * The outcome of a call that the gateway refused while the other session's feedback is kept. A provider that
     * refuses a long prompt with a plain 400 cannot be told apart from its other client errors.
     */
    static ReviewOutcome outcome(ReviewModelCalls.Answer.Refused answer) {
        return switch (answer.reason()) {
            case "BUDGET", "WORK_SPENT" -> ReviewOutcome.LIMIT_REACHED;
            case "WORK_TIME", "NO_ANSWER" -> ReviewOutcome.TIMED_OUT;
            case "STATUS_413" -> ReviewOutcome.TOO_LONG;
            case "RESPONSE_UNREADABLE", "RESPONSE_TOO_LARGE" -> ReviewOutcome.ANSWER_INVALID;
            default -> ReviewOutcome.PROVIDER_REFUSED;
        };
    }

    /**
     * An answer for the work that the check refused: the request stores {@code CHECK_REFUSED} with the step that refused
     * it, when the commit answers the request. The counter counts only a stored step; the line also says when the commit
     * did not record it, as when a newer claim holds the attempt.
     */
    void checkedWork(
            UUID attemptId, long leaseEpoch, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        boolean stored = result instanceof CommitResult.WorkKept || answered(result);
        if (stored) counts.checkRefused(reason);
        logCheck(
                attemptId,
                leaseEpoch,
                review,
                reason,
                result,
                stored
                        ? "The work place refused the mentor's answer; the request records why"
                        : "The work place refused the mentor's answer; the commit did not record it");
    }

    /**
     * An answer for the page that the check refused: the request stores {@code CHECK_REFUSED} without the step, so only
     * the line names it.
     */
    void checkedPage(
            UUID attemptId, long leaseEpoch, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        logCheck(
                attemptId,
                leaseEpoch,
                review,
                reason,
                result,
                answered(result)
                        ? "The practice page refused the mentor's answer; the request records the refusal"
                        : "The practice page refused the mentor's answer; the commit did not record it");
    }

    private static boolean answered(CommitResult result) {
        return result instanceof CommitResult.Settled settled && settled.end() == MentorAttempt.EndReason.ANSWERED;
    }

    private static void logCheck(
            UUID attemptId,
            long leaseEpoch,
            SealedReviewRef review,
            CheckRefusal reason,
            CommitResult result,
            String message) {
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.check_refused")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", attemptId)
                .addKeyValue("mentor.attempt.epoch", leaseEpoch)
                .addKeyValue("mentor.check.refusal", reason.name())
                .addKeyValue("mentor.attempt.end_reason", shownToStaff(end(result)))
                // What the check said can quote the model's answer, so it is not logged.
                .log(message);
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
        if (ONLY_COUNTED.equals(reason)
                || (ONLY_COUNTED_FOR_A_PERSON.equals(reason) && call.scope() instanceof ReviewScope.Personal)) return;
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

    /**
     * What a final refusal ends the attempt of this owner with. A work place and a team have no person and no consent:
     * their {@code AI_CHOICE} means that the workspace no longer allows the model.
     */
    static Refusal refusal(ReviewScope scope, String reason) {
        return !(scope instanceof ReviewScope.Personal) && "AI_CHOICE".equals(reason)
                ? Refusal.NOT_ADMITTED
                : Refusal.ofCall(reason);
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

    private static MentorCount unavailable(ReviewScope owner) {
        return switch (owner) {
            case ReviewScope.Personal _ -> MentorCount.PROVIDER_UNAVAILABLE_PERSON;
            case ReviewScope.WorkPlace _ -> MentorCount.PROVIDER_UNAVAILABLE_WORK_PLACE;
            case ReviewScope.Team _ -> MentorCount.PROVIDER_UNAVAILABLE_TEAM;
        };
    }

    /** The series of a page refusal. {@link #outcome} gives no other outcome than the ones that have one. */
    private static MentorCount pageCount(ReviewOutcome page) {
        return switch (page) {
            case LIMIT_REACHED -> MentorCount.REVIEW_CALL_REFUSED_PAGE_LIMIT_REACHED;
            case TIMED_OUT -> MentorCount.REVIEW_CALL_REFUSED_PAGE_TIMED_OUT;
            case TOO_LONG -> MentorCount.REVIEW_CALL_REFUSED_PAGE_TOO_LONG;
            case ANSWER_INVALID -> MentorCount.REVIEW_CALL_REFUSED_PAGE_ANSWER_INVALID;
            case PROVIDER_REFUSED -> MentorCount.REVIEW_CALL_REFUSED_PAGE_PROVIDER_REFUSED;
            default -> throw new IllegalArgumentException("A page call has no refusal " + page.name());
        };
    }
}
