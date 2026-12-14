package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the due review attempts (RV3a2-1): the work call of a sealed review, then the practice-page call. It has its own
 * schedule, apart from the review pass, so a slow model call never delays intake, the timeouts or the team endings. Each
 * tick takes the accounts that have a review attempt to claim now, the one whose request ends first leading, across
 * every account, and runs at most {@link #SLOTS} of them at once, each on its own virtual thread. An account that still
 * runs is not started again. A failed listing is counted as the step {@code run} and tried again at the next tick.
 *
 * <p>Each step runs in its own transaction and the runner holds none: the claim, the prepare, the work-place read, the
 * model calls, the checks and the commit. A caller that held one while the model answers could hold the person's fences
 * for minutes and deadlock with an erasure.
 *
 * <p>The work outcome is the code that the commit records for the work: {@code SUBMITTED} when preparation took the
 * checked feedback, {@code NOTHING_TO_SAY} when the composer withheld every result (its withheld drafts are still
 * submitted), or the reason it stayed silent. The practice-page call runs after the work call, from the person's own
 * results and earlier page feedback, and nothing of it reaches the work call. Its code is the advice outcome, on the
 * same terms, or {@code NOT_RUN} when the person has no unmet practice in the review. When the gateway refused only the
 * page's call, the code says why ({@link #PAGE_REFUSALS}), so missing page feedback never reads as nothing to say. No
 * check-in is agreed, so the contact outcome is {@code NO_CHECK_IN}.
 *
 * <p>A work call that the gateway refused for good, such as a spent budget, ends the attempt at once with its refusal.
 * One that it could not make for a passing reason commits nothing: the lease lapses, and a later claim tries the attempt
 * again until its claims run out. A page call after a work call ends the attempt only for a reason that concerns the
 * whole attempt; any other refusal commits the work, and the page's refusal as its outcome ({@link #leavesTheWork}).
 *
 * <p>Each request that one of its transactions settles counts its work outcome ({@link MentorMetrics#REVIEW_OUTCOME}):
 * the decision's code, or {@code NOT_RUN} for a request that failed.
 */
@Component
@ConditionalOnAgentRuntime
@OwnerScope.StoredOwnerOperation
@WorkspaceAgnostic("It iterates accounts, not workspaces: each account's work runs bound to that account alone")
@RequiredArgsConstructor
class MentorReviewRunner {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewRunner.class);

    /** How long a claim holds an attempt: both reads, both model calls and their checks fit in it. */
    static final Duration LEASE = Duration.ofMinutes(10);

    /**
     * The end of the lease that the page's call leaves free, so a page call that runs out of time still leaves the
     * attempt the time to commit the work's checked feedback.
     */
    static final Duration COMMIT_MARGIN = Duration.ofMinutes(1);

    /** At most this many accounts' review attempts run at once on one replica. */
    static final int SLOTS = 4;

    /** Ends that a person's own choice or the work's lifecycle causes: the line is information, not a warning. */
    private static final Set<MentorAttempt.EndReason> EXPECTED_ENDS =
            Set.of(MentorAttempt.EndReason.CONSENT_CHANGED, MentorAttempt.EndReason.AUTHORIZATION_CHANGED);

    /**
     * The mentor call guard's gateway reason. The attempt stores it as a changed authorization, but its counter value
     * stays apart and its line is a warning: a defect in the guard looks the same as work that was removed.
     */
    static final String GUARD_REFUSAL = "REVIEW_UNAVAILABLE";

    /** The refusal counter's value for a refusal that a later claim meets with a new call. */
    private static final String PASSING = "passing";

    /** The refusals that {@link #refusal} gives, each a value of the refusal counter's tag. */
    static final List<Refusal> REFUSALS = List.of(
            Refusal.CONSENT_CHANGED,
            Refusal.AUTHORIZATION_CHANGED,
            Refusal.NOT_ADMITTED,
            Refusal.LIMITS_CHANGED,
            Refusal.STALE_ATTEMPT,
            Refusal.PROVIDER_UNAVAILABLE);

    /** The advice outcomes that {@link #pageRefusal} gives, each a value of the refusal counter's tag. */
    static final List<ReviewOutcome> PAGE_REFUSALS = List.of(
            ReviewOutcome.LIMIT_REACHED,
            ReviewOutcome.TIMED_OUT,
            ReviewOutcome.NO_CAPACITY,
            ReviewOutcome.TOO_LONG,
            ReviewOutcome.PROVIDER_UNAVAILABLE);

    private final MentorAttempts attempts;
    private final MentorReviewRepository reviews;
    private final MentorReviewIntakePass intake;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final WorkPlaceCompositions workPlaces;
    private final PracticePageCompositions pages;
    private final ReviewModelCalls calls;
    private final OnWorkFeedback onWork;
    private final MentorReviewProperties properties;
    private final MeterRegistry meters;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Starts the next accounts' review attempts, the account whose request ends first leading, while fewer than
     * {@link #SLOTS} run. It returns at once: each attempt runs on its own thread, and a failed one is counted and left
     * for a later claim.
     */
    @Scheduled(fixedDelay = 15, initialDelay = 45, timeUnit = TimeUnit.SECONDS)
    public void tick() {
        if (!properties.enabled()) return;
        List<Long> due;
        try {
            due = intake.due(SLOTS * 4);
        } catch (RuntimeException failed) {
            meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", "run").increment();
            log.warn("The mentor's review runner could not list the due accounts; the next tick tries again", failed);
            return;
        }
        for (long account : due) {
            if (running.size() >= SLOTS) return;
            if (!running.add(account)) continue;
            threads.execute(() -> {
                try {
                    var _ = run(account);
                } catch (RuntimeException failed) {
                    meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", "run")
                            .increment();
                    log.warn(
                            "The mentor's review attempt failed for one account; its lease lapses and a later claim"
                                    + " tries it again",
                            failed);
                } finally {
                    running.remove(account);
                }
            });
        }
    }

    /** The attempt step reads 0 from start on the runtime that runs it, so its alert has a series before a failure. */
    @PostConstruct
    void registerFailures() {
        var _ = meters.counter(MentorMetrics.REVIEW_PASS_FAILURES, "step", "run");
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }

    /** Runs the account's next due review attempt, if any; the number of attempts it ended. */
    int run(long account) {
        int ended = 0;
        for (var lease : attempts.claim(account, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, LEASE))
            if (answer(lease) instanceof CommitResult.Settled) ended++;
        return ended;
    }

    private @Nullable CommitResult answer(AttemptLease lease) {
        var prepared = attempts.prepare(lease);
        if (prepared instanceof PrepareResult.Refused) settled(ReviewOutcome.NOT_RUN);
        if (!(prepared instanceof PrepareResult.Prepared(FrozenRoute route, var ignored))) return null;
        @Nullable SealedReviewRef review = sealed(lease).orElse(null);
        if (review == null) return decide(lease, ReviewOutcome.HANDOFF_EXPIRED);
        // A newer review of the same work speaks for it and for the page now, so this one makes no paid call (V6).
        if (superseded(review)) return decide(lease, ReviewOutcome.SUPERSEDED);
        WorkPlaceCompositions.@Nullable Prompt prompt =
                workPlaces.prompt(review).orElse(null);
        Step work;
        // No handoff leaves only the work silent: the page reads the person's own results, which a review with no copy
        // on the work, such as one in a workspace whose work copy is off, still has.
        if (prompt == null) work = Step.of(ReviewOutcome.HANDOFF_EXPIRED);
        else
            switch (calls.ask(new ReviewModelCalls.Call(
                    lease.attemptId(),
                    lease.leaseEpoch(),
                    lease.leasedUntil(),
                    new ReviewScope.Personal(lease.accountId()),
                    route,
                    review,
                    prompt))) {
                case ReviewModelCalls.Answer.Refused(String reason, boolean ended) -> {
                    return refused(lease, review, reason, ended, null);
                }
                case ReviewModelCalls.Answer.NoCall ignoredCall -> work = Step.of(ReviewOutcome.ANSWER_INVALID);
                case ReviewModelCalls.Answer.Called(String arguments, String model) ->
                    work = switch (workPlaces.call(
                            PlaceKind.WORK_PLACE, review, prompt, prompt.toolName(), arguments)) {
                        case WorkPlaceCompositions.Check.Refused ignoredCheck -> Step.of(ReviewOutcome.CHECK_REFUSED);
                        case WorkPlaceCompositions.Check.Checked(String ignoredDraftId, List<FeedbackDraft> drafts) ->
                            drafts.isEmpty()
                                    ? Step.of(ReviewOutcome.NOTHING_TO_SAY)
                                    : new Step(
                                            silent(drafts) ? ReviewOutcome.NOTHING_TO_SAY : ReviewOutcome.SUBMITTED,
                                            composedBy(drafts, model));
                    };
            }
        // The page's session is built and called only after the work place's call, and it reads nothing of it: the
        // shared wording never depends on the person's private feedback (ADR 0160, amendment of 2026-12-14, item 6).
        PracticePageCompositions.@Nullable Prompt pagePrompt =
                pages.prompt(review, lease.accountId()).orElse(null);
        if (pagePrompt == null) return submit(lease, work, null);
        Step page;
        switch (calls.ask(new ReviewModelCalls.Call(
                lease.attemptId(),
                lease.leaseEpoch(),
                // With no work call there is nothing to keep, so the page's call may use the whole lease.
                prompt == null
                        ? lease.leasedUntil()
                        : lease.leasedUntil().minus(COMMIT_MARGIN),
                new ReviewScope.Personal(lease.accountId()),
                route,
                review,
                pagePrompt))) {
            case ReviewModelCalls.Answer.Refused(String reason, boolean ended) -> {
                return refused(
                        lease, review, reason, ended, prompt != null && leavesTheWork(reason, ended) ? work : null);
            }
            case ReviewModelCalls.Answer.NoCall ignoredCall -> page = Step.of(ReviewOutcome.ANSWER_INVALID);
            case ReviewModelCalls.Answer.Called(String arguments, String model) ->
                page = switch (pages.call(review, lease.accountId(), pagePrompt, pagePrompt.toolName(), arguments)) {
                    case WorkPlaceCompositions.Check.Refused ignoredCheck -> Step.of(ReviewOutcome.CHECK_REFUSED);
                    case WorkPlaceCompositions.Check.Checked(String ignoredDraftId, List<FeedbackDraft> drafts) ->
                        new Step(
                                drafts.stream().allMatch(draft -> draft.state() == FeedbackState.WITHHELD)
                                        ? ReviewOutcome.NOTHING_TO_SAY
                                        : ReviewOutcome.SUBMITTED,
                                composedBy(drafts, model));
                };
        }
        return submit(lease, work, page);
    }

    /** One call's outcome code and the drafts that a commit submits for it. */
    private record Step(ReviewOutcome outcome, List<FeedbackDraft> drafts) {
        static Step of(ReviewOutcome outcome) {
            return new Step(outcome, List.of());
        }
    }

    /**
     * Commits both outcomes with their feedback; preparation admits each inside the commit. A refused package rolls that
     * commit back, and the refusal is committed as its outcome instead, with the other's feedback kept (V21).
     */
    private CommitResult submit(AttemptLease lease, Step work, @Nullable Step page) {
        try {
            return commit(
                    lease,
                    new Outcome.Reviewed(
                            new ReviewDecision(
                                    work.outcome(),
                                    page == null ? null : page.outcome(),
                                    ReviewOutcome.NO_CHECK_IN,
                                    null),
                            work.drafts(),
                            page == null ? List.of() : page.drafts()));
        } catch (ReviewKindRules.PageRefused refused) {
            return submit(lease, work, Step.of(refusal(refused.reason())));
        } catch (OnWorkFeedback.Refused refused) {
            return submit(lease, Step.of(refusal(refused.reason())), page);
        }
    }

    private static ReviewOutcome refusal(OnWorkFeedback.Reason reason) {
        return switch (reason) {
            case NOT_SEALED -> ReviewOutcome.NOT_ENABLED;
            case SUPERSEDED -> ReviewOutcome.SUPERSEDED;
            case RECIPIENT_UNAVAILABLE -> ReviewOutcome.OWNER_UNAVAILABLE;
            case OTHER_CONTENT -> ReviewOutcome.DIGEST_CONFLICT;
            case NOT_PUBLISHABLE -> ReviewOutcome.GATE_REFUSED;
        };
    }

    /**
     * A refused call. One that a later claim would meet again ends the attempt now, as R2 § 2.3 maps the refusal, so
     * the request settles with its reason on this claim. A passing one commits nothing, so a later claim calls again.
     * Each refusal is counted by what it became, and its log line names the gateway's reason.
     *
     * @param kept the work's checked answer, when only the page's call was refused ({@link #leavesTheWork}): it commits
     *     now, whether the refusal is final or passing, and the refusal is the page's outcome
     */
    private @Nullable CommitResult refused(
            AttemptLease lease, SealedReviewRef review, String reason, boolean ended, @Nullable Step kept) {
        @Nullable Refusal refusal = ended ? refusal(reason) : null;
        meters.counter(
                        MentorMetrics.REVIEW_CALL_REFUSED,
                        "refusal",
                        kept != null ? tag(pageRefusal(reason)) : tag(reason, refusal))
                .increment();
        @Nullable
        CommitResult result = kept != null
                ? submit(lease, kept, Step.of(pageRefusal(reason)))
                : refusal == null ? null : commit(lease, new Outcome.Failed(refusal));
        // The line names what the commit stored, not what it was asked to store: a lost lease stores nothing.
        MentorAttempt.@Nullable EndReason end = result instanceof CommitResult.Settled settled ? settled.end() : null;
        boolean expected = end == null
                || (kept != null ? !ended : EXPECTED_ENDS.contains(end) && !GUARD_REFUSAL.equals(reason));
        log.atLevel(expected ? Level.INFO : Level.WARN)
                .addKeyValue("event.name", "mentor.review.call_refused")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", lease.attemptId())
                .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                .addKeyValue("mentor.call.reason", reason)
                .addKeyValue("mentor.attempt.end_reason", end == null ? "NONE" : end.name())
                .log(
                        refusal == null && kept == null
                                ? "The mentor's review call was refused for a passing reason; a later claim calls again"
                                : end == null
                                        ? "The mentor's review call was refused after its lease ended; nothing changed"
                                        : kept != null
                                                ? "The mentor's practice-page call was refused; the attempt ended"
                                                        + " without practice-page feedback"
                                                : "The mentor's review call was refused; the attempt and its request"
                                                        + " ended");
        return result;
    }

    /**
     * Whether a refusal of the page's call concerns that call alone, so the work's checked feedback still commits: the
     * budget, the call bound, the time, the gateway's capacity or the provider. The size of the person's private
     * feedback can cause each of them, and no private signal decides whether the feedback on the work is released (ADR
     * 0160, amendment of 2026-12-14, item 6). A refusal of the person's AI choice, authority or route, or a lost lease,
     * is about the whole attempt.
     */
    private static boolean leavesTheWork(String reason, boolean ended) {
        return !ended
                || switch (refusal(reason)) {
                    case LIMITS_CHANGED, PROVIDER_UNAVAILABLE -> true;
                    // The page's time ends before the lease does (COMMIT_MARGIN); the fence's own refusal is a lost lease.
                    case STALE_ATTEMPT -> reason.equals("WORK_TIME");
                    default -> false;
                };
    }

    /** Each value of the refusal counter reads 0 from start, so its alert has a series before the first refusal. */
    @PostConstruct
    void registerRefusals() {
        var tags = new ArrayList<>(List.of(PASSING, tag(GUARD_REFUSAL, Refusal.AUTHORIZATION_CHANGED)));
        for (Refusal refusal : REFUSALS) tags.add(tag(refusal.name(), refusal));
        for (ReviewOutcome page : PAGE_REFUSALS) tags.add(tag(page));
        for (String tag : tags) {
            var _ = meters.counter(MentorMetrics.REVIEW_CALL_REFUSED, "refusal", tag);
        }
    }

    private static String tag(String reason, @Nullable Refusal refusal) {
        if (refusal == null) return PASSING;
        return (GUARD_REFUSAL.equals(reason) ? GUARD_REFUSAL : refusal.name()).toLowerCase(Locale.ROOT);
    }

    /** A refusal of the page's call alone has its own values: even a passing one is never called again. */
    private static String tag(ReviewOutcome page) {
        return "page_" + page.name().toLowerCase(Locale.ROOT);
    }

    /**
     * The advice outcome of a page call that the gateway refused while the work's feedback was kept. A provider that
     * refuses a long prompt with a plain 400 cannot be told apart from its other client errors.
     */
    static ReviewOutcome pageRefusal(String reason) {
        return switch (reason) {
            case "BUDGET", "BUDGET_HELD", "WORK_SPENT" -> ReviewOutcome.LIMIT_REACHED;
            case "WORK_TIME", "STATUS_408", "STATUS_504" -> ReviewOutcome.TIMED_OUT;
            case "CAPACITY", "CALLS_IN_FLIGHT", "CONTEXT_BUSY", "STATUS_429" -> ReviewOutcome.NO_CAPACITY;
            case "STATUS_413", "RESPONSE_TOO_LARGE" -> ReviewOutcome.TOO_LONG;
            default -> ReviewOutcome.PROVIDER_UNAVAILABLE;
        };
    }

    /**
     * What a final refusal of the gateway ends the attempt with. A spent budget or epoch is a limit, and a review that
     * the guard no longer admits is a changed authorization, as the request's own authority check records it. An
     * attempt whose lease or work time already ended can commit nothing. Any other final refusal is the provider's.
     */
    static Refusal refusal(String reason) {
        return switch (reason) {
            case "AI_CHOICE" -> Refusal.CONSENT_CHANGED;
            case "TEAM_AI_NOT_PERMITTED", "AUTHORITY_CHANGED", GUARD_REFUSAL -> Refusal.AUTHORIZATION_CHANGED;
            case "ROUTE_CHANGED", "PROTOCOL_UNSUPPORTED" -> Refusal.NOT_ADMITTED;
            case "BUDGET", "WORK_SPENT" -> Refusal.LIMITS_CHANGED;
            case "ATTEMPT_ENDED", "WORK_TIME" -> Refusal.STALE_ATTEMPT;
            default -> Refusal.PROVIDER_UNAVAILABLE;
        };
    }

    private CommitResult decide(AttemptLease lease, ReviewOutcome work) {
        return commit(lease, new Outcome.Reviewed(decision(work)));
    }

    /** The commit, counted when it settled the request: a fenced or stale attempt settled nothing. */
    private CommitResult commit(AttemptLease lease, Outcome outcome) {
        var result = attempts.commit(lease, outcome);
        if (result instanceof CommitResult.Settled(MentorAttempt.EndReason end, MentorRequest.State state)
                && end != MentorAttempt.EndReason.FENCED
                && end != MentorAttempt.EndReason.VERSION_STALE) {
            @Nullable
            ReviewOutcome work =
                    outcome instanceof Outcome.Reviewed(ReviewDecision decision, var ignoredWork, var ignoredPage)
                                    && state == MentorRequest.State.ANSWERED
                            ? decision.work()
                            : null;
            settled(work == null ? ReviewOutcome.NOT_RUN : work);
        }
        return result;
    }

    private void settled(ReviewOutcome work) {
        meters.counter(MentorMetrics.REVIEW_OUTCOME, "outcome", work.name()).increment();
    }

    /** The work outcome alone: the page's call did not run, and no check-in is agreed. */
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

    private static List<FeedbackDraft> composedBy(List<FeedbackDraft> drafts, String model) {
        return drafts.stream().map(draft -> composedBy(draft, model)).toList();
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

    private boolean superseded(SealedReviewRef review) {
        return Boolean.TRUE.equals(
                transactions.execute(status -> onWork.superseded(review.workspaceId(), review.reviewId())));
    }

    /** The sealed review that the attempt's request answers, read under the account's owner scope. */
    private Optional<SealedReviewRef> sealed(AttemptLease lease) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(lease.accountId());
            return reviews.sealedOf(lease.accountId(), lease.requestId()).flatMap(ReviewKindRules::ref);
        }));
    }
}
