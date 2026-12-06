package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs one account's due review attempts (RV3a2-1): the work call of a sealed review. Each step runs in its own
 * transaction and the runner holds none: the claim, the prepare, the work-place read, the model call, the check and the
 * commit. A caller that held one while the model answers could hold the person's fences for minutes and deadlock with
 * an erasure.
 *
 * <p>The work outcome is the one code that the commit records: {@code SUBMITTED} when preparation took the checked
 * feedback, {@code NOTHING_TO_SAY} when the composer withheld every result (its withheld drafts are still submitted),
 * or the reason it stayed silent. Advice is not written in this layer, and no check-in is agreed, so the
 * contact outcome is {@code NO_CHECK_IN}. A call that the gateway could not make for a passing reason commits nothing:
 * the lease lapses, and a later claim tries the attempt again until its claims run out.
 */
@Component
@ConditionalOnAgentRuntime
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class MentorReviewRunner {
    /** How long a claim holds an attempt: the work-place read, the model call and the check fit in it. */
    static final Duration LEASE = Duration.ofMinutes(10);

    private final MentorAttempts attempts;
    private final MentorReviewRepository reviews;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final WorkPlaceCompositions workPlaces;
    private final ReviewModelCalls calls;

    /** Runs the account's next due review attempt, if any; the number of attempts it ended. */
    int run(long account) {
        int ended = 0;
        for (var lease : attempts.claim(account, WorkClass.BACKGROUND, 1, LEASE))
            if (answer(lease) instanceof CommitResult.Settled) ended++;
        return ended;
    }

    private @Nullable CommitResult answer(AttemptLease lease) {
        if (!(attempts.prepare(lease) instanceof PrepareResult.Prepared(FrozenRoute route, var ignored))) return null;
        @Nullable SealedReviewRef review = sealed(lease).orElse(null);
        if (review == null) return decide(lease, ReviewOutcome.HANDOFF_EXPIRED);
        WorkPlaceCompositions.@Nullable Prompt prompt =
                workPlaces.prompt(review).orElse(null);
        if (prompt == null) return decide(lease, ReviewOutcome.HANDOFF_EXPIRED);
        var answer = calls.ask(new ReviewModelCalls.Call(
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil(),
                new ReviewScope.Personal(lease.accountId()),
                route,
                review,
                prompt));
        return switch (answer) {
            case ReviewModelCalls.Answer.Refused(String reason, boolean ended) -> refused(lease, reason, ended);
            case ReviewModelCalls.Answer.NoCall ignoredCall -> decide(lease, ReviewOutcome.ANSWER_INVALID);
            case ReviewModelCalls.Answer.Called(String arguments, String model) ->
                switch (workPlaces.check(review, prompt, arguments)) {
                    case WorkPlaceCompositions.Check.Refused ignoredCheck -> decide(lease, ReviewOutcome.CHECK_REFUSED);
                    case WorkPlaceCompositions.Check.Checked(List<FeedbackDraft> drafts) ->
                        drafts.isEmpty()
                                ? decide(lease, ReviewOutcome.NOTHING_TO_SAY)
                                : submit(
                                        lease,
                                        silent(drafts) ? ReviewOutcome.NOTHING_TO_SAY : ReviewOutcome.SUBMITTED,
                                        drafts.stream()
                                                .map(draft -> composedBy(draft, model))
                                                .toList());
                };
        };
    }

    /**
     * Commits the work outcome {@code SUBMITTED} with the feedback; preparation admits it inside the commit. A refused
     * package rolls that commit back, and the refusal is committed as the work outcome instead (V21).
     */
    private CommitResult submit(AttemptLease lease, ReviewOutcome work, List<FeedbackDraft> drafts) {
        try {
            return attempts.commit(lease, new Outcome.Reviewed(decision(work), drafts));
        } catch (OnWorkFeedback.Refused refused) {
            return decide(
                    lease,
                    switch (refused.reason()) {
                        case NOT_SEALED -> ReviewOutcome.NOT_ENABLED;
                        case RECIPIENT_UNAVAILABLE -> ReviewOutcome.OWNER_UNAVAILABLE;
                        case OTHER_CONTENT -> ReviewOutcome.DIGEST_CONFLICT;
                        case NOT_PUBLISHABLE -> ReviewOutcome.GATE_REFUSED;
                    });
        }
    }

    /**
     * A refused call. One that ended the attempt's right to call ends it as R2 § 2.3 maps the refusal; a passing one
     * commits nothing, so a later claim calls again.
     */
    private @Nullable CommitResult refused(AttemptLease lease, String reason, boolean ended) {
        if (!ended) return null;
        var refusal = switch (reason) {
            case "AI_CHOICE", "TEAM_AI_NOT_PERMITTED" -> Refusal.CONSENT_CHANGED;
            case "ROUTE_CHANGED", "PROTOCOL_UNSUPPORTED" -> Refusal.LIMITS_CHANGED;
            default -> Refusal.STALE_ATTEMPT;
        };
        return attempts.commit(lease, new Outcome.Failed(refusal));
    }

    private CommitResult decide(AttemptLease lease, ReviewOutcome work) {
        return attempts.commit(lease, new Outcome.Reviewed(decision(work)));
    }

    /** The work outcome; advice is not run in this layer, and no check-in is agreed. */
    private static ReviewDecision decision(ReviewOutcome work) {
        return new ReviewDecision(work, null, ReviewOutcome.NO_CHECK_IN, null);
    }

    /**
     * Whether the composer said nothing: a quiet answer withholds every result, so each draft is withheld by the
     * composer. Those drafts are still submitted, so the review's feedback records why nothing reached the work.
     */
    private static boolean silent(List<FeedbackDraft> drafts) {
        return drafts.stream()
                .allMatch(draft -> draft.state() == FeedbackState.WITHHELD
                        && draft.stopReason() == FeedbackStopReason.COMPOSER_WITHHELD);
    }

    /** The draft builder names the sealed job's model; the words are the mentor's model's. */
    private static FeedbackDraft composedBy(FeedbackDraft draft, String model) {
        return new FeedbackDraft(
                draft.id(),
                draft.workspaceId(),
                draft.reviewId(),
                draft.itemId(),
                draft.developerId(),
                draft.destination(),
                draft.state(),
                draft.stopReason(),
                draft.body(),
                draft.basis(),
                draft.copies(),
                draft.checks(),
                draft.composition(),
                draft.page(),
                model);
    }

    /** The sealed review that the attempt's request answers, read under the account's owner scope. */
    private Optional<SealedReviewRef> sealed(AttemptLease lease) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(lease.accountId());
            return reviews.sealedOf(lease.accountId(), lease.requestId()).flatMap(ReviewKindRules::ref);
        }));
    }
}
