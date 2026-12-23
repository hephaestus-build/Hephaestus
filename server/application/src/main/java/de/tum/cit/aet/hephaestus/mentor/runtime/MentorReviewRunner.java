package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewSessions.Asked;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewSessions.Refused;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewSessions.Step;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import java.io.Serial;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the due review attempts (RV3a2-1): the work call of a sealed review, owned by its author or by its work place
 * (ADR 0160). It has its own schedule, apart from the review pass, so a slow model call never delays intake, the
 * timeouts or the team endings. Each tick takes the accounts that have a review attempt to claim now, then the work
 * places, in each the one whose request ends first leading, and runs at most {@link #SLOTS} owners at once, each on its
 * own virtual thread. An owner that still runs is not started again. The slots that they leave free run the project
 * teams' work, one team per slot: first a member's question in a team review's discussion, through
 * {@link TeamQuestionWork}, then the team's review attempt, through {@link TeamReviewWork}. A failed listing is counted
 * as the step {@code run} and tried again at the next tick.
 *
 * <p>Both owners take the same decision. A work place's runs with no personal context: it is bound to the work place
 * alone, reads only the review's work-place handoff and the work's public history, and records no advice and no
 * contact.
 *
 * <p>Each step runs in its own transaction and the runner holds none: the claim, the prepare, the work-place read, the
 * model calls, the checks and the commit. A caller that held one while the model answers could hold the person's fences
 * for minutes and deadlock with an erasure.
 *
 * <p>The work outcome is the one code that the commit records: {@code SUBMITTED} when preparation took the checked
 * feedback, {@code NOTHING_TO_SAY} when the composer withheld every result (its withheld drafts are still submitted)
 * or when the developer answered every point it could raise (its quiet drafts are submitted, and no model is
 * called), or the reason it stayed silent. No check-in is agreed, so the contact outcome is {@code NO_CHECK_IN}.
 *
 * <p>A person's attempt stores its work outcome and submits that feedback as soon as the answer is checked, before it
 * reads anything for the person's practice page. No later step changes it, and a later claim of the attempt does not
 * ask for it again. The attempt then decides that page, from the person's own results and earlier page feedback. Its
 * code is the advice outcome, on the same terms, or {@code NOT_RUN} when the person has no unmet practice in the
 * review. A work place has no person, so no page.
 *
 * <p>An answer that the output limit cut is asked once more with a lean call; when that one is cut too, the outcome is
 * {@code OUTPUT_LIMIT}. An answer that the check refused is asked again with the reasons, a fixed number of times ({@link
 * ReviewSessions#CORRECTIONS}). A work call that the gateway refused for good, such as a spent budget, ends the attempt
 * at once with its refusal. When the provider refused only that call, the page is still decided. A call that the gateway
 * could not make for a passing reason commits nothing: the lease lapses, and a later claim tries again until the claims
 * run out, for the page alone when the work is stored. A page call refused for good ends the attempt for a reason that
 * concerns the whole attempt. Any other final refusal commits the page's refusal as its outcome beside the stored work
 * ({@link ReviewCallRefusals#leavesTheWork}). An error while the page is decided lets the lease lapse too.
 *
 * <p>Each request counts its work outcome once, when one of the runner's transactions stores it or settles the request
 * without it ({@link MentorMetrics#REVIEW_OUTCOME}): the decision's code, or {@code NOT_RUN} for a request that failed.
 */
@Component
@ConditionalOnAgentRuntime
@WorkspaceAgnostic("It iterates owners, not workspaces: each owner's work runs bound to that owner alone")
class MentorReviewRunner {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewRunner.class);

    /** How long a claim holds an attempt: both reads, the model calls and their checks fit in it. */
    static final Duration LEASE = Duration.ofMinutes(10);

    /** The end of the lease that the calls leave free, so an attempt whose calls run out of time can still commit. */
    static final Duration COMMIT_MARGIN = Duration.ofMinutes(1);

    /** At most this many review attempts run at once on one replica. */
    static final int SLOTS = 4;

    private final MentorAttempts attempts;
    private final MentorWorkPlaceAttempts places;
    private final MentorReviewIntakePass intake;
    private final TransactionTemplate transactions;
    private final WorkPlaceCompositions workPlaces;
    private final ReviewSessions sessions;
    private final OnWorkFeedback onWork;
    private final MentorReviewProperties properties;
    private final MeterRegistry meters;
    private final MentorTeamAttempts teamAttempts;
    private final TeamReviewWork teamWork;
    private final TeamQuestionWork questionWork;
    private final Slots running = new Slots();

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /** The attempt step's failures. It is bound here, so its alert has a series that reads 0 before a failure. */
    private final MentorCounts counts;

    private final ReviewCallRefusals refusals;

    MentorReviewRunner(
            MentorAttempts attempts,
            MentorWorkPlaceAttempts places,
            MentorReviewIntakePass intake,
            TransactionTemplate transactions,
            WorkPlaceCompositions workPlaces,
            ReviewSessions sessions,
            OnWorkFeedback onWork,
            MentorReviewProperties properties,
            MeterRegistry meters,
            MentorTeamAttempts teamAttempts,
            TeamReviewWork teamWork,
            TeamQuestionWork questionWork) {
        this.attempts = attempts;
        this.places = places;
        this.intake = intake;
        this.transactions = transactions;
        this.workPlaces = workPlaces;
        this.sessions = sessions;
        this.onWork = onWork;
        this.properties = properties;
        this.meters = meters;
        this.teamAttempts = teamAttempts;
        this.teamWork = teamWork;
        this.questionWork = questionWork;
        this.counts = new MentorCounts(meters);
        this.refusals = new ReviewCallRefusals(counts);
    }

    /**
     * Starts the next owners' review attempts, the owner whose request ends first leading, while fewer than
     * {@link #SLOTS} run. It returns at once: each attempt runs on its own thread, and a failed one is counted and left
     * for a later claim.
     */
    @Scheduled(fixedDelay = 15, initialDelay = 45, timeUnit = TimeUnit.SECONDS)
    public void tick() {
        if (!properties.enabled()) return;
        List<ReviewScope> due = new ArrayList<>();
        try {
            intake.due(SLOTS * 4).forEach(account -> due.add(new ReviewScope.Personal(account)));
            due.addAll(places.due(SLOTS * 4));
        } catch (RuntimeException failed) {
            counts.increment(MentorCount.REVIEW_RUN_FAILED);
            log.warn("The mentor's review runner could not list the due owners; the next tick tries again", failed);
        }
        for (var owner : due) {
            if (running.full()) break;
            if (!running.take(owner)) continue;
            threads.execute(() -> {
                try {
                    var _ = switch (owner) {
                        case ReviewScope.Personal(long account) -> run(account);
                        case ReviewScope.WorkPlace place -> run(place);
                        case ReviewScope.Team ignored -> 0;
                    };
                } catch (RuntimeException failed) {
                    counts.increment(MentorCount.REVIEW_RUN_FAILED);
                    log.warn(
                            "The mentor's review attempt failed for one owner; its lease lapses and a later claim"
                                    + " tries it again",
                            new TextlessFailure(failed));
                } finally {
                    running.free(owner);
                }
            });
        }
        teams();
    }

    /**
     * Starts the next project teams' work in the slots that the accounts left free: for each team with mentor work, on
     * its own thread, at most one member's question through {@link TeamQuestionWork}, then at most one review attempt
     * through {@link TeamReviewWork}. The question goes first, because a member waits for its answer. The team's claim
     * allows the two leases side by side.
     */
    private void teams() {
        ReviewScope.@Nullable Team after = null;
        List<ReviewScope.Team> page;
        do {
            try {
                page = teamAttempts.teams(after, MentorReviewPass.OWNERS_PER_PAGE);
            } catch (RuntimeException failed) {
                counts.increment(MentorCount.REVIEW_RUN_FAILED);
                log.warn("The mentor's review runner could not list the teams; the next tick tries again", failed);
                return;
            }
            for (var team : page) {
                if (running.full()) return;
                if (!running.take(team)) continue;
                threads.execute(() -> {
                    try {
                        for (var lease : teamAttempts.claim(team, WorkClass.INTERACTIVE, 1, LEASE)) {
                            var _ = questionWork.run(lease);
                        }
                        for (var lease : teamAttempts.claim(team, WorkClass.BACKGROUND, 1, LEASE)) {
                            var _ = teamWork.run(lease);
                        }
                    } catch (TeamReviewEndings.Busy _) {
                        log.debug("A team's refused work found its rows held; the next tick tries it again");
                    } catch (RuntimeException failed) {
                        counts.increment(MentorCount.REVIEW_RUN_FAILED);
                        log.warn(
                                "The mentor's review or question attempt failed for one team; its lease lapses and a"
                                        + " later claim tries it again",
                                new TextlessFailure(failed));
                    } finally {
                        running.free(team);
                    }
                });
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == MentorReviewPass.OWNERS_PER_PAGE);
    }

    @PreDestroy
    void stop() {
        threads.shutdownNow();
    }

    /** Runs the account's next due review attempt, if any; the number of attempts it ended. */
    int run(long account) {
        int ended = 0;
        for (var lease : attempts.claim(account, MentorRequest.Kind.REVIEW, WorkClass.BACKGROUND, 1, LEASE))
            if (answer(personal(lease)) instanceof CommitResult.Settled) ended++;
        return ended;
    }

    /** Runs the work place's next due review attempt, if any; the number of attempts it ended. */
    int run(ReviewScope.WorkPlace place) {
        var lease = places.claim(place, LEASE).orElse(null);
        return lease != null && answer(workPlace(lease)) instanceof CommitResult.Settled ? 1 : 0;
    }

    /**
     * The runner's {@link #SLOTS}, each with the owner of the attempt that runs in it. A work place and a team run one at
     * a time. An account's reviews run side by side: each is of other work, whose feedback never waits for the practice
     * page of an earlier one. The listing leaves out an attempt that a live lease holds, so a running review takes no
     * second slot. Only the scheduler's thread takes a slot.
     */
    private static final class Slots {
        /** Each owner with the number of its attempts that run. */
        private final Map<ReviewScope, Integer> owners = new ConcurrentHashMap<>();

        /** Takes a slot for the owner's next attempt; false when that owner may not run a second one. */
        boolean take(ReviewScope owner) {
            if (!(owner instanceof ReviewScope.Personal) && owners.containsKey(owner)) return false;
            owners.merge(owner, 1, Integer::sum);
            return true;
        }

        void free(ReviewScope owner) {
            owners.computeIfPresent(owner, (ignored, running) -> running == 1 ? null : running - 1);
        }

        /** Whether every slot runs an account's, a work place's or a team's attempt. */
        boolean full() {
            return owners.values().stream().mapToInt(Integer::intValue).sum() >= SLOTS;
        }
    }

    /**
     * One held attempt's steps. A person's and a work place's attempt take the same decision on the work; only the
     * binding of each step differs, and only a person's attempt stores the work before it ends.
     *
     * @param workKept whether the attempt's request already has its work outcome, so only the page is left
     */
    private record Work(
            ReviewScope scope,
            UUID attemptId,
            long leaseEpoch,
            Instant leasedUntil,
            Supplier<PrepareResult> prepare,
            Supplier<Optional<SealedReviewRef>> sealed,
            Function<Outcome.Reviewed, CommitResult> keepWork,
            Function<Outcome, CommitResult> commit,
            boolean workKept) {
        /** Whether no later claim follows. Each claim of an attempt starts an epoch. */
        boolean last() {
            return leaseEpoch >= MentorAttempt.MAX_CLAIMS;
        }

        Work afterWork() {
            return new Work(scope, attemptId, leaseEpoch, leasedUntil, prepare, sealed, keepWork, commit, true);
        }
    }

    private Work personal(AttemptLease lease) {
        return new Work(
                new ReviewScope.Personal(lease.accountId()),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil(),
                () -> attempts.prepare(lease),
                () -> intake.sealed(lease),
                work -> attempts.keepWork(lease, work),
                outcome -> attempts.commit(lease, outcome),
                intake.workKept(lease));
    }

    private Work workPlace(WorkPlaceAttemptLease lease) {
        return new Work(
                lease.place(),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil(),
                () -> places.prepare(lease),
                () -> places.sealed(lease),
                // Nothing follows a work place's decision on the work, so storing it is the commit.
                work -> places.commit(lease, work),
                outcome -> places.commit(lease, outcome),
                false);
    }

    private @Nullable CommitResult answer(Work lease) {
        var prepared = lease.prepare().get();
        if (prepared instanceof PrepareResult.Refused && !lease.workKept()) settled(ReviewOutcome.NOT_RUN);
        if (!(prepared instanceof PrepareResult.Prepared(FrozenRoute route, var ignored))) return null;
        @Nullable SealedReviewRef review = lease.sealed().get().orElse(null);
        if (review == null) return decide(lease, ReviewOutcome.HANDOFF_EXPIRED);
        // A newer review of the same work speaks for it and for the page now, so this one makes no paid call (V6).
        if (superseded(review)) return decide(lease, ReviewOutcome.SUPERSEDED);
        // An earlier claim stored the work, so only the page is left.
        if (lease.workKept() && lease.scope() instanceof ReviewScope.Personal(long account))
            return page(lease, account, route, review, null);
        WorkPlaceCompositions.@Nullable Session session =
                workPlaces.prompt(review).orElse(null);
        var work = work(lease, route, review, session);
        // Another review communicated on the work meanwhile: the session starts once more and reads what it said. It
        // decides afresh, also about an edit, because its history shows each comment that stands now.
        if (work instanceof Step changed && changed.refusal() == CheckRefusal.PUBLIC_HISTORY_CHANGED) {
            session = workPlaces.prompt(review).orElse(null);
            work = work(lease, route, review, session);
            if (work instanceof Refused again && again.earlier() == null)
                work = new Refused(again.call(), again.answer(), changed);
        }
        work = standing(lease, work);
        return switch (work) {
            // The provider will not take this one call, so the page is decided without it.
            case Refused(ReviewModelCalls.Call call, ReviewModelCalls.Answer.Refused refused, var _)
            when lease.scope() instanceof ReviewScope.Personal(long account)
                    && ReviewCallRefusals.onlyThisCall(refused) -> {
                var kept = refusals.end(
                        call, refused, _ -> keepWork(lease, review, Step.of(ReviewCallRefusals.outcome(refused))));
                yield kept instanceof CommitResult.WorkKept
                        ? page(lease.afterWork(), account, route, review, null)
                        : kept;
            }
            // After a passing refusal the lease lapses, and a later claim calls again.
            case Refused(ReviewModelCalls.Call call, ReviewModelCalls.Answer.Refused refused, var _) ->
                refusals.end(call, refused, outcome -> commit(lease, outcome));
            case Step decided -> {
                if (!(lease.scope() instanceof ReviewScope.Personal(long account)))
                    yield submit(lease, review, decided, null);
                // With no handoff there is nothing to store before the page.
                if (session == null) yield page(lease, account, route, review, decided);
                var kept = keepWork(lease, review, decided);
                yield kept instanceof CommitResult.WorkKept
                        ? page(lease.afterWork(), account, route, review, null)
                        : kept;
            }
        };
    }

    /**
     * The answer before a refused further call stands when no later claim can ask again, or when the calls used the time
     * of the claim: a later claim would use it for the same calls, and the page would never get its call.
     */
    private Asked standing(Work lease, Asked work) {
        if (!(work instanceof Refused refused)) return work;
        var earlier = refused.earlier();
        var answer = refused.answer();
        boolean outOfTime = answer.reason().equals("WORK_TIME");
        if (earlier == null || !(outOfTime || (lease.last() && !answer.ended()))) return work;
        refusals.end(
                refused.call(),
                new ReviewModelCalls.Answer.Refused(answer.reason(), false),
                outcome -> commit(lease, outcome));
        return earlier;
    }

    /** The work's session, and the check of its answer. */
    private Asked work(
            Work lease, FrozenRoute route, SealedReviewRef review, WorkPlaceCompositions.@Nullable Session session) {
        return switch (session) {
            // No handoff leaves only the work silent: the page reads the person's own results, which a review with no
            // copy on the work, such as one in a workspace whose work copy is off, still has.
            case null -> Step.of(withoutHandoff(review));
            case WorkPlaceCompositions.Session.Quiet(List<FeedbackDraft> drafts) ->
                new Step(ReviewOutcome.NOTHING_TO_SAY, drafts, null);
            case WorkPlaceCompositions.Session.Open(WorkPlaceCompositions.Prompt prompt) ->
                sessions.ask(
                        call(lease, route, review, prompt),
                        arguments ->
                                workPlaces.call(PlaceKind.WORK_PLACE, review, prompt, prompt.toolName(), arguments),
                        MentorReviewRunner::silent);
        };
    }

    /**
     * Stores the work outcome with its feedback, which preparation admits in the same transaction. A refused package
     * rolls it back, and the refusal is stored as the outcome instead (V21).
     */
    private CommitResult keepWork(Work lease, SealedReviewRef review, Step work) {
        CommitResult result;
        try {
            result =
                    lease.keepWork().apply(new Outcome.Reviewed(decision(lease, work, null), work.drafts(), List.of()));
        } catch (OnWorkFeedback.Refused refused) {
            return keepWork(lease, review, Step.of(refusal(refused.reason())));
        }
        if (result instanceof CommitResult.WorkKept) settled(work.outcome());
        else if (settles(result)) settled(ReviewOutcome.NOT_RUN);
        if (work.refusal() != null) checkRefused(lease, review, work.refusal(), result);
        return result;
    }

    /**
     * The person's practice page ({@link ReviewSessions#page}), then the attempt's commit. The page's session is built
     * and called only after the work is stored.
     *
     * @param work the work's silence to commit beside the page, or null when the request already has its work outcome
     */
    private @Nullable CommitResult page(
            Work lease, long account, FrozenRoute route, SealedReviewRef review, @Nullable Step work) {
        // MentorAttemptCalls.CALLS_PER_EPOCH bounds a claim's calls. A further call in one epoch must raise it.
        return switch (sessions.page(review, account, prompt -> call(lease, route, review, prompt))) {
            case null -> submit(lease, review, work, null);
            case Step decided -> submit(lease, review, work, decided);
            case Refused(ReviewModelCalls.Call call, ReviewModelCalls.Answer.Refused refused, var _) -> {
                // Nothing is committed: the lease lapses, and a later claim asks for the page alone. The last claim
                // stores the reason instead.
                if (lease.workKept() && !lease.last() && ReviewCallRefusals.later(refused))
                    yield refusals.end(
                            call,
                            new ReviewModelCalls.Answer.Refused(refused.reason(), false),
                            outcome -> commit(lease, outcome));
                yield lease.workKept() && ReviewCallRefusals.leavesTheWork(call.scope(), refused)
                        ? refusals.page(call, refused, outcome -> submit(lease, review, work, Step.of(outcome)))
                        : refusals.end(call, refused, outcome -> commit(lease, outcome));
            }
        };
    }

    private static ReviewModelCalls.Call call(
            Work lease, FrozenRoute route, SealedReviewRef review, ReviewModelCalls.Prompt prompt) {
        return new ReviewModelCalls.Call(
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil().minus(COMMIT_MARGIN),
                lease.scope(),
                route,
                review,
                prompt,
                false);
    }

    /**
     * Commits the outcomes that the request does not have yet, with their feedback; preparation admits each inside the
     * commit. A refused package rolls that commit back, and the refusal is committed as its outcome instead (V21).
     */
    private CommitResult submit(Work lease, SealedReviewRef review, @Nullable Step work, @Nullable Step page) {
        CommitResult result;
        try {
            result = commit(
                    lease,
                    new Outcome.Reviewed(
                            decision(lease, work, page),
                            work == null ? List.of() : work.drafts(),
                            page == null ? List.of() : page.drafts()));
        } catch (ReviewKindRules.PageRefused refused) {
            return submit(lease, review, work, Step.of(refusal(refused.reason())));
        } catch (OnWorkFeedback.Refused refused) {
            return submit(lease, review, Step.of(refusal(refused.reason())), page);
        }
        if (work != null && work.refusal() != null) checkRefused(lease, review, work.refusal(), result);
        if (page != null && page.refusal() != null) pageCheckRefused(lease, review, page.refusal(), result);
        return result;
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

    private CommitResult decide(Work lease, ReviewOutcome work) {
        return commit(lease, new Outcome.Reviewed(decision(lease, Step.of(work), null)));
    }

    /**
     * A refused answer: the request stores {@code CHECK_REFUSED} with the step that refused it, when the commit answers
     * the request. The counter counts only a stored step; the line also says when the commit did not record it, as when
     * a newer claim holds the attempt.
     * What the step said can quote the model's answer, so it is not logged.
     */
    private void checkRefused(Work lease, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        boolean stored = result instanceof CommitResult.WorkKept || answered(result);
        if (stored) counts.checkRefused(reason);
        logCheckRefused(
                lease,
                review,
                reason,
                result,
                stored
                        ? "The work place refused the mentor's answer; the request records why"
                        : "The work place refused the mentor's answer; the commit did not record it");
    }

    /** A refused page answer: the request stores {@code CHECK_REFUSED} without the step, so only the line names it. */
    private void pageCheckRefused(Work lease, SealedReviewRef review, CheckRefusal reason, CommitResult result) {
        logCheckRefused(
                lease,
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

    private static void logCheckRefused(
            Work lease, SealedReviewRef review, CheckRefusal reason, CommitResult result, String message) {
        log.atWarn()
                .addKeyValue("event.name", "mentor.review.check_refused")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", lease.attemptId())
                .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                .addKeyValue("mentor.check.refusal", reason.name())
                .addKeyValue(
                        "mentor.attempt.end_reason",
                        result instanceof CommitResult.Settled settled
                                ? settled.end().name()
                                : "NONE")
                .log(message);
    }

    /** The commit, counted when it settled the request: a fenced or stale attempt settled nothing. */
    private CommitResult commit(Work lease, Outcome outcome) {
        var result = lease.commit().apply(outcome);
        // A request that stored its work outcome earlier counted it then.
        if (!lease.workKept() && settles(result)) {
            @Nullable
            ReviewOutcome work = outcome instanceof Outcome.Reviewed(ReviewDecision decision, var _, var _)
                            && result instanceof CommitResult.Settled settled
                            && settled.request() == MentorRequest.State.ANSWERED
                    ? decision.work()
                    : null;
            settled(work == null ? ReviewOutcome.NOT_RUN : work);
        }
        return result;
    }

    private static boolean settles(CommitResult result) {
        return result instanceof CommitResult.Settled settled
                && settled.end() != MentorAttempt.EndReason.FENCED
                && settled.end() != MentorAttempt.EndReason.VERSION_STALE;
    }

    private void settled(ReviewOutcome work) {
        meters.counter(MentorMetrics.REVIEW_OUTCOME, "outcome", work.name()).increment();
    }

    /**
     * The outcomes of one attempt; no check-in is agreed. It names no work outcome when the request already has one. A
     * work place has no page and no contact, so its decision names the work outcome alone.
     */
    private static ReviewDecision decision(Work lease, @Nullable Step work, @Nullable Step page) {
        @Nullable ReviewOutcome outcome = work == null ? null : work.outcome();
        @Nullable CheckRefusal refusal = work == null ? null : work.refusal();
        return lease.scope() instanceof ReviewScope.WorkPlace
                ? new ReviewDecision(outcome, null, null, null, refusal)
                : new ReviewDecision(
                        outcome, page == null ? null : page.outcome(), ReviewOutcome.NO_CHECK_IN, null, refusal);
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

    /**
     * Why a review has no work-place handoff to read. Only a handoff that the seal had to write is HANDOFF_EXPIRED, also
     * when it could not build it: no record keeps that failure apart from an expiry. "Had to" reads today's feedback
     * settings, as no record keeps the seal's, and a refused read of the public history lands here too. A Not met
     * result that stays private only for its missing linked author, or only for its practice's feedback mode or the
     * work copy setting, is withheld feedback. A partial review's silence is no pass: a capture or evidence failure is
     * never a claim about the work.
     */
    private ReviewOutcome withoutHandoff(SealedReviewRef review) {
        var silence = workPlaces.silence(review).orElse(null);
        if (silence == null) return ReviewOutcome.HANDOFF_EXPIRED;
        // An issue or a pull request review: only its one person's page is decided.
        if (silence == WorkPlaceCompositions.Silence.NO_WORK_PLACE) return ReviewOutcome.NOT_RUN;
        if (silence == WorkPlaceCompositions.Silence.NO_LINKED_AUTHOR) return ReviewOutcome.NO_LINKED_AUTHOR;
        if (silence == WorkPlaceCompositions.Silence.NOT_ENABLED) return ReviewOutcome.NOT_ENABLED;
        return partial(review) ? ReviewOutcome.REVIEW_PARTIAL : ReviewOutcome.NOTHING_TO_SAY;
    }

    private boolean partial(SealedReviewRef review) {
        return Boolean.TRUE.equals(transactions.execute(status -> onWork.status(review.workspaceId(), review.reviewId())
                .filter(ReviewStatus.PARTIAL::equals)
                .isPresent()));
    }

    private boolean superseded(SealedReviewRef review) {
        return Boolean.TRUE.equals(
                transactions.execute(status -> onWork.superseded(review.workspaceId(), review.reviewId())));
    }

    /**
     * An account's or a team's attempt failure with its class and stack only. The attempt sends the model call and
     * parses its reply, so the message or a cause can quote model, provider or Slack text, which no log may carry.
     */
    private static final class TextlessFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        TextlessFailure(Throwable failed) {
            super(failed.getClass().getName(), null, false, true);
            setStackTrace(failed.getStackTrace());
        }
    }
}
