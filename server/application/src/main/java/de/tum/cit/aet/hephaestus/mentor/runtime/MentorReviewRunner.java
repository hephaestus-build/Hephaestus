package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewStatus;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.Serial;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
import org.slf4j.event.Level;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs the due review attempts (RV3a2-1): the work call of a sealed review, owned by its author or by its work place
 * (ADR 0160). It has its own schedule, apart from the review pass, so a slow model call never delays intake, the
 * timeouts or the team endings. Each tick takes the accounts that have a review attempt to claim now, then the work
 * places, in each the one whose request ends first leading, and runs at most {@link #SLOTS} owners at once, each on its
 * own virtual thread. An owner that still runs is not started again. The slots that they leave free run the project
 * teams' review attempts, one per team, through {@link TeamReviewWork}. A failed listing is counted as the step
 * {@code run} and tried again at the next tick.
 *
 * <p>Both owners take the same decision. A work place's runs with no personal context: it is bound to the work place
 * alone, reads only the review's work-place handoff and the work's public history, and records no advice and no
 * contact.
 *
 * <p>Each step runs in its own transaction and the runner holds none: the claim, the prepare, the work-place read, the
 * model call, the check and the commit. A caller that held one while the model answers could hold the person's fences
 * for minutes and deadlock with an erasure.
 *
 * <p>The work outcome is the one code that the commit records: {@code SUBMITTED} when preparation took the checked
 * feedback, {@code NOTHING_TO_SAY} when the composer withheld every result (its withheld drafts are still submitted),
 * or the reason it stayed silent. Advice is not written in this layer, and no check-in is agreed, so the
 * contact outcome is {@code NO_CHECK_IN}. A call that the gateway refused for good, such as a spent budget, ends the
 * attempt at once with its refusal. A call that it could not make for a passing reason commits nothing: the lease
 * lapses, and a later claim tries the attempt again until its claims run out.
 *
 * <p>Each request that one of its transactions settles counts its work outcome ({@link MentorMetrics#REVIEW_OUTCOME}):
 * the decision's code, or {@code NOT_RUN} for a request that failed.
 */
@Component
@ConditionalOnAgentRuntime
@OwnerScope.StoredOwnerOperation
@WorkspaceAgnostic("It iterates owners, not workspaces: each owner's work runs bound to that owner alone")
class MentorReviewRunner {
    private static final Logger log = LoggerFactory.getLogger(MentorReviewRunner.class);

    /** How long a claim holds an attempt: the work-place read, the model call and the check fit in it. */
    static final Duration LEASE = Duration.ofMinutes(10);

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

    /** The refusals that {@link #refusal} gives, each a value of the refusal counter's tag. */
    static final List<Refusal> REFUSALS = List.of(
            Refusal.CONSENT_CHANGED,
            Refusal.AUTHORIZATION_CHANGED,
            Refusal.NOT_ADMITTED,
            Refusal.LIMITS_CHANGED,
            Refusal.STALE_ATTEMPT,
            Refusal.PROVIDER_UNAVAILABLE);

    private final MentorAttempts attempts;
    private final MentorWorkPlaceAttempts places;
    private final MentorReviewRepository reviews;
    private final MentorReviewIntakePass intake;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final WorkPlaceCompositions workPlaces;
    private final ReviewModelCalls calls;
    private final OnWorkFeedback onWork;
    private final MentorReviewProperties properties;
    private final MeterRegistry meters;
    private final MentorTeamAttempts teamAttempts;
    private final ObjectProvider<TeamReviewWork> teamWork;
    private final Set<ReviewScope> running = ConcurrentHashMap.newKeySet();
    private final Set<ReviewScope.Team> runningTeams = ConcurrentHashMap.newKeySet();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    /** The attempt step's failures. It is bound here, so its alert has a series that reads 0 before a failure. */
    private final MentorCounts counts;

    MentorReviewRunner(
            MentorAttempts attempts,
            MentorWorkPlaceAttempts places,
            MentorReviewRepository reviews,
            MentorReviewIntakePass intake,
            OwnerScope owners,
            TransactionTemplate transactions,
            WorkPlaceCompositions workPlaces,
            ReviewModelCalls calls,
            OnWorkFeedback onWork,
            MentorReviewProperties properties,
            MeterRegistry meters,
            MentorTeamAttempts teamAttempts,
            ObjectProvider<TeamReviewWork> teamWork) {
        this.attempts = attempts;
        this.places = places;
        this.reviews = reviews;
        this.intake = intake;
        this.owners = owners;
        this.transactions = transactions;
        this.workPlaces = workPlaces;
        this.calls = calls;
        this.onWork = onWork;
        this.properties = properties;
        this.meters = meters;
        this.teamAttempts = teamAttempts;
        this.teamWork = teamWork;
        this.counts = new MentorCounts(meters);
    }

    /**
     * Starts the next accounts' review attempts, the account whose request ends first leading, while fewer than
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
            if (due.isEmpty()) return;
        }
        for (var owner : due) {
            if (busy()) break;
            if (!running.add(owner)) continue;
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
                    running.remove(owner);
                }
            });
        }
        teams();
    }

    /**
     * Starts the next project teams' review attempts in the slots that the accounts left free: for each team with
     * mentor work, at most one attempt, claimed and run on its own thread through {@link TeamReviewWork}. While no bean
     * implements it, nothing is claimed, and the review pass ends each team review at its deadline.
     */
    private void teams() {
        @Nullable TeamReviewWork work = teamWork.getIfAvailable();
        if (work == null) return;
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
                if (busy()) return;
                if (!runningTeams.add(team)) continue;
                threads.execute(() -> {
                    try {
                        for (var lease : teamAttempts.claim(team, WorkClass.BACKGROUND, 1, LEASE)) {
                            var _ = work.run(lease);
                        }
                    } catch (TeamReviewEndings.Busy _) {
                        log.debug("A team's refused review found its rows held; the next tick tries it again");
                    } catch (RuntimeException failed) {
                        counts.increment(MentorCount.REVIEW_RUN_FAILED);
                        log.warn(
                                "The mentor's review attempt failed for one team; its lease lapses and a later claim"
                                        + " tries it again",
                                new TextlessFailure(failed));
                    } finally {
                        runningTeams.remove(team);
                    }
                });
            }
            if (!page.isEmpty()) after = page.getLast();
        } while (page.size() == MentorReviewPass.OWNERS_PER_PAGE);
    }

    /** Whether every slot runs an account's, a work place's or a team's attempt. */
    private boolean busy() {
        return running.size() + runningTeams.size() >= SLOTS;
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
     * One held attempt's steps. A person's and a work place's attempt take the same decision; only the binding of each
     * step differs.
     */
    private record Work(
            ReviewScope scope,
            UUID attemptId,
            long leaseEpoch,
            Instant leasedUntil,
            Supplier<PrepareResult> prepare,
            Supplier<Optional<SealedReviewRef>> sealed,
            Function<Outcome, CommitResult> commit) {}

    private Work personal(AttemptLease lease) {
        return new Work(
                new ReviewScope.Personal(lease.accountId()),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil(),
                () -> attempts.prepare(lease),
                () -> sealed(lease),
                outcome -> attempts.commit(lease, outcome));
    }

    private Work workPlace(WorkPlaceAttemptLease lease) {
        return new Work(
                lease.place(),
                lease.attemptId(),
                lease.leaseEpoch(),
                lease.leasedUntil(),
                () -> places.prepare(lease),
                () -> places.sealed(lease),
                outcome -> places.commit(lease, outcome));
    }

    private @Nullable CommitResult answer(Work lease) {
        var prepared = lease.prepare().get();
        if (prepared instanceof PrepareResult.Refused) settled(ReviewOutcome.NOT_RUN);
        if (!(prepared instanceof PrepareResult.Prepared(FrozenRoute route, var ignored))) return null;
        @Nullable SealedReviewRef review = lease.sealed().get().orElse(null);
        if (review == null) return decide(lease, ReviewOutcome.HANDOFF_EXPIRED);
        WorkPlaceCompositions.@Nullable Prompt prompt =
                workPlaces.prompt(review).orElse(null);
        if (prompt == null) return decide(lease, withoutHandoff(review));
        // A newer review of the same work speaks for it now, so this one makes no paid call (V6).
        if (superseded(review)) return decide(lease, ReviewOutcome.SUPERSEDED);
        var answer = calls.ask(new ReviewModelCalls.Call(
                lease.attemptId(), lease.leaseEpoch(), lease.leasedUntil(), lease.scope(), route, review, prompt));
        return switch (answer) {
            case ReviewModelCalls.Answer.Refused(String reason, boolean ended) -> refused(lease, review, reason, ended);
            case ReviewModelCalls.Answer.NoCall ignoredCall -> decide(lease, ReviewOutcome.ANSWER_INVALID);
            case ReviewModelCalls.Answer.Called(String arguments, String model) ->
                switch (workPlaces.call(PlaceKind.WORK_PLACE, review, prompt, prompt.toolName(), arguments)) {
                    case WorkPlaceCompositions.Check.Refused ignoredCheck -> decide(lease, ReviewOutcome.CHECK_REFUSED);
                    case WorkPlaceCompositions.Check.Checked(String ignoredDraftId, List<FeedbackDraft> drafts) ->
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
    private CommitResult submit(Work lease, ReviewOutcome work, List<FeedbackDraft> drafts) {
        try {
            return commit(lease, new Outcome.Reviewed(decision(lease, work), drafts));
        } catch (OnWorkFeedback.Refused refused) {
            return decide(
                    lease,
                    switch (refused.reason()) {
                        case NOT_SEALED -> ReviewOutcome.NOT_ENABLED;
                        case SUPERSEDED -> ReviewOutcome.SUPERSEDED;
                        case RECIPIENT_UNAVAILABLE -> ReviewOutcome.OWNER_UNAVAILABLE;
                        case OTHER_CONTENT -> ReviewOutcome.DIGEST_CONFLICT;
                        case NOT_PUBLISHABLE -> ReviewOutcome.GATE_REFUSED;
                    });
        }
    }

    /**
     * A refused call. One that a later claim would meet again ends the attempt now, as R2 § 2.3 maps the refusal, so
     * the request settles with its reason on this claim. A passing one commits nothing, so a later claim calls again.
     * Each refusal is counted by what it became, and its log line names the gateway's reason.
     */
    private @Nullable CommitResult refused(Work lease, SealedReviewRef review, String reason, boolean ended) {
        @Nullable Refusal refusal = ended ? refusal(lease.scope(), reason) : null;
        meters.counter(MentorMetrics.REVIEW_CALL_REFUSED, "refusal", tag(reason, refusal))
                .increment();
        @Nullable CommitResult result = refusal == null ? null : commit(lease, new Outcome.Failed(refusal));
        // The line names what the commit stored, not what it was asked to store: a lost lease stores nothing.
        MentorAttempt.@Nullable EndReason end = result instanceof CommitResult.Settled settled ? settled.end() : null;
        boolean expected = end == null || (EXPECTED_ENDS.contains(end) && !GUARD_REFUSAL.equals(reason));
        log.atLevel(expected ? Level.INFO : Level.WARN)
                .addKeyValue("event.name", "mentor.review.call_refused")
                .addKeyValue("workspace.id", review.workspaceId())
                .addKeyValue("review.id", review.reviewId())
                .addKeyValue("mentor.attempt.id", lease.attemptId())
                .addKeyValue("mentor.attempt.epoch", lease.leaseEpoch())
                .addKeyValue("mentor.call.reason", reason)
                .addKeyValue("mentor.attempt.end_reason", end == null ? "NONE" : end.name())
                .log(
                        refusal == null
                                ? "The mentor's review call was refused for a passing reason; a later claim calls again"
                                : end == null
                                        ? "The mentor's review call was refused after its lease ended; nothing changed"
                                        : "The mentor's review call was refused; the attempt and its request ended");
        return result;
    }

    /** Each value of the refusal counter reads 0 from start, so its alert has a series before the first refusal. */
    @PostConstruct
    void registerRefusals() {
        var _ = meters.counter(MentorMetrics.REVIEW_CALL_REFUSED, "refusal", tag(null));
        for (Refusal refusal : REFUSALS) {
            var _ = meters.counter(MentorMetrics.REVIEW_CALL_REFUSED, "refusal", tag(refusal));
        }
        var _ = meters.counter(
                MentorMetrics.REVIEW_CALL_REFUSED, "refusal", tag(GUARD_REFUSAL, Refusal.AUTHORIZATION_CHANGED));
    }

    private static String tag(String reason, @Nullable Refusal refusal) {
        return refusal != null && GUARD_REFUSAL.equals(reason) ? GUARD_REFUSAL.toLowerCase(Locale.ROOT) : tag(refusal);
    }

    private static String tag(@Nullable Refusal refusal) {
        return refusal == null ? "passing" : refusal.name().toLowerCase(Locale.ROOT);
    }

    /**
     * What a final refusal ends the attempt of this owner with. A work place has no person and no consent: its
     * {@code AI_CHOICE} means that the workspace no longer allows the model.
     */
    static Refusal refusal(ReviewScope scope, String reason) {
        return scope instanceof ReviewScope.WorkPlace && "AI_CHOICE".equals(reason)
                ? Refusal.NOT_ADMITTED
                : refusal(reason);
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

    private CommitResult decide(Work lease, ReviewOutcome work) {
        return commit(lease, new Outcome.Reviewed(decision(lease, work)));
    }

    /** The commit, counted when it settled the request: a fenced or stale attempt settled nothing. */
    private CommitResult commit(Work lease, Outcome outcome) {
        var result = lease.commit().apply(outcome);
        if (result instanceof CommitResult.Settled(MentorAttempt.EndReason end, MentorRequest.State state)
                && end != MentorAttempt.EndReason.FENCED
                && end != MentorAttempt.EndReason.VERSION_STALE) {
            @Nullable
            ReviewOutcome work = outcome instanceof Outcome.Reviewed(ReviewDecision decision, var ignored)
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

    /**
     * The work outcome; advice is not run in this layer, and no check-in is agreed. A work place has no advice and no
     * contact, so its decision names the work outcome alone.
     */
    private static ReviewDecision decision(Work lease, ReviewOutcome work) {
        return lease.scope() instanceof ReviewScope.WorkPlace
                ? new ReviewDecision(work, null, null, null)
                : new ReviewDecision(work, null, ReviewOutcome.NO_CHECK_IN, null);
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

    /**
     * Why a review has no work-place handoff to read. Only a handoff that the seal had to write is HANDOFF_EXPIRED, also
     * when it could not build it: no record keeps that failure apart from an expiry. "Had to" reads today's feedback
     * settings, as no record keeps the seal's, and a refused read of the public history lands here too. A Not met result that stays private
     * only for its missing linked author is withheld feedback, and a partial review's silence is no pass: a capture or
     * evidence failure is never a claim about the work.
     */
    private ReviewOutcome withoutHandoff(SealedReviewRef review) {
        var silence = workPlaces.silence(review).orElse(null);
        if (silence == null) return ReviewOutcome.HANDOFF_EXPIRED;
        if (silence == WorkPlaceCompositions.Silence.NO_LINKED_AUTHOR) return ReviewOutcome.NO_LINKED_AUTHOR;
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

    /** The sealed review that the attempt's request answers, read under the account's owner scope. */
    private Optional<SealedReviewRef> sealed(AttemptLease lease) {
        return Objects.requireNonNull(transactions.execute(status -> {
            owners.ofJob(lease.accountId());
            return reviews.sealedOf(lease.accountId(), lease.requestId()).flatMap(ReviewKindRules::ref);
        }));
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
