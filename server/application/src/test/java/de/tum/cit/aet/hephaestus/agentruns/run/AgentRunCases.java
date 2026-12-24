package de.tum.cit.aet.hephaestus.agentruns.run;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand.BACKGROUND;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand.BATCH;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand.INTERACTIVE;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.ANSWER;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.DRAFT_REPORT;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.FEEDBACK;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.REVIEW;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.REVIEW_COMPOSE;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunKind.TURN;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLife.Time;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The runs, the changes and the queues that {@link AgentRunLifeTest} and {@link AgentRunOrderTest} give to the rule, and
 * {@link AgentRunsIntegrationTest} to the rule and to PostgreSQL.
 */
final class AgentRunCases {

    static final Duration AGING = Duration.ofMinutes(10);
    static final AgentRunLife.Leases LEASES = new AgentRunLife.Leases(Duration.ofMinutes(5), Duration.ofMinutes(1));

    /** The kinds that a sandbox claims. */
    static final Set<AgentRunKind> SANDBOX = EnumSet.of(REVIEW, REVIEW_COMPOSE, TURN, DRAFT_REPORT);

    /** Every kind but the retired one, which the rule leaves out. */
    private static final Set<AgentRunKind> KINDS = EnumSet.complementOf(EnumSet.of(AgentRunKind.DIGEST));

    private static final Duration DELAY = Duration.ofSeconds(30);
    private static final Duration DEFERRAL = Duration.ofSeconds(5);

    private AgentRunCases() {}

    static Duration minutes(int minutes) {
        return Duration.ofMinutes(minutes);
    }

    // The life of one run

    /** The run that a change meets. {@code claim} is the claim that a holder or the reaper names. */
    record Target(AgentRunRef ref, String subject, AgentRunLife life, int claim, Instant moment) {}

    interface Rule {
        Optional<AgentRunLife> apply(Target run, Time time);
    }

    interface Statement {
        /** Whether the statement changed the run. */
        boolean write(AgentRunRepository runs, Target run, AgentRunTiming.Reading time);
    }

    /** One change, as the rule makes it and as the statement writes it. */
    record Change(String name, boolean stale, Rule rule, Statement statement) {
        Change ofAnotherClaim() {
            return new Change(name + " of another claim", true, rule, statement);
        }

        Target target(AgentRunRef ref, String subject, AgentRunLife life, Instant moment) {
            return new Target(ref, subject, life, life.epoch() + (stale ? 1 : 0), moment);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static Change change(String name, Rule rule, Statement statement) {
        return new Change(name, false, rule, statement);
    }

    static Change claim() {
        long ttl = LEASES.run().toSeconds();
        long turn = LEASES.conversation().toSeconds();
        return change("claim", (run, time) -> run.life().claim(time, LEASES), (runs, run, time) -> {
            AgentRunRef ref = run.ref();
            var lease = run.life().heldByServer()
                    ? runs.claimServer(ref.id(), ref.workspaceId(), ttl, turn)
                    : runs.claimSubject(
                            ref.workspaceId(),
                            run.subject(),
                            List.of(run.life().kind().name()),
                            ttl,
                            turn,
                            time);
            return lease.isPresent();
        });
    }

    static Change renew() {
        return change(
                "renew",
                (run, time) -> run.life().renew(run.claim(), time, LEASES),
                (runs, run, time) -> runs.renew(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.claim(),
                                LEASES.run().toSeconds(),
                                LEASES.conversation().toSeconds(),
                                time)
                        .isPresent());
    }

    static Change requeue(AgentRuns.Charge charge, @Nullable AgentRunHold hold) {
        return change(
                "requeue " + charge + " " + hold,
                (run, time) -> run.life().requeue(run.claim(), charge, time.now(), DELAY, hold),
                (runs, run, time) -> runs.requeue(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.claim(),
                                AgentRunLife.spent(charge),
                                DELAY.toSeconds(),
                                hold == null ? null : hold.name())
                        == 1);
    }

    static Change defer(@Nullable AgentRunHold hold) {
        return change(
                "defer " + hold,
                (run, time) -> run.life().defer(run.claim(), time.now(), DEFERRAL, hold),
                (runs, run, time) -> runs.defer(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.claim(),
                                DEFERRAL.toSeconds(),
                                hold == null ? null : hold.name())
                        .isPresent());
    }

    static Change hold(AgentRunHold hold) {
        return change(
                "hold " + hold,
                (run, time) -> run.life().hold(hold, time.now(), DELAY),
                (runs, run, time) ->
                        runs.hold(run.ref().id(), run.ref().workspaceId(), hold.name(), DELAY.toSeconds()) == 1);
    }

    static Change release(AgentRunHold hold) {
        return change(
                "release " + hold,
                (run, time) -> run.life().release(hold, time.now()),
                (runs, run, time) ->
                        !runs.releaseHolds(run.ref().workspaceId(), hold.name()).isEmpty());
    }

    static Change end() {
        return change(
                "end",
                (run, time) -> run.life().end(run.claim(), AgentRunStopReason.COMPLETED),
                (runs, run, time) -> runs.end(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.claim(),
                                AgentRunStopReason.COMPLETED.name())
                        == 1);
    }

    static Change cancel() {
        return change(
                "cancel",
                (run, time) -> run.life().cancel(),
                (runs, run, time) -> runs.cancel(run.ref().id(), run.ref().workspaceId()) == 1);
    }

    static Change endBy(Duration in) {
        return change(
                "end by " + offset(in),
                (run, time) -> run.life().endBy(run.moment().plus(in)),
                (runs, run, time) -> runs.endBy(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.moment().plus(in))
                        == 1);
    }

    static Change limit(Duration in) {
        return change(
                "limit to " + offset(in),
                (run, time) -> run.life().limit(run.claim(), run.moment().plus(in)),
                (runs, run, time) -> runs.limit(
                                run.ref().id(),
                                run.ref().workspaceId(),
                                run.claim(),
                                run.moment().plus(in))
                        == 1);
    }

    static Change takeBack() {
        return change(
                "take back",
                (run, time) -> run.life().takeBack(run.claim(), time, DELAY),
                (runs, run, time) -> runs.requeueExpired(
                                run.ref().id(), run.ref().workspaceId(), run.claim(), DELAY.toSeconds(), time)
                        == 1);
    }

    static Change replace() {
        return change(
                "replace",
                (run, time) -> run.life().replace(run.claim(), time),
                (runs, run, time) ->
                        runs.endExpiredForContinuation(run.ref().id(), run.ref().workspaceId(), run.claim(), time)
                                == 1);
    }

    static Change endLate(AgentRunStopReason reason) {
        return change(
                "end late " + reason,
                (run, time) -> run.life().endLate(run.claim(), reason, time, true),
                (runs, run, time) ->
                        runs.endExpired(run.ref().id(), run.ref().workspaceId(), run.claim(), reason.name(), time)
                                == 1);
    }

    static List<Change> changes() {
        return List.of(
                claim(),
                renew(),
                renew().ofAnotherClaim(),
                requeue(AgentRuns.Charge.FREE, null),
                requeue(AgentRuns.Charge.SPEND, AgentRunHold.BUDGET),
                requeue(AgentRuns.Charge.SPEND, null).ofAnotherClaim(),
                defer(null),
                defer(AgentRunHold.MODEL_POOL).ofAnotherClaim(),
                hold(AgentRunHold.SANDBOX_ROOM),
                release(AgentRunHold.BUDGET),
                end(),
                end().ofAnotherClaim(),
                cancel(),
                endBy(DELAY),
                endBy(minutes(20)),
                limit(minutes(20)),
                limit(DELAY).ofAnotherClaim(),
                takeBack(),
                takeBack().ofAnotherClaim(),
                replace(),
                replace().ofAnotherClaim(),
                endLate(AgentRunStopReason.DEADLINE),
                endLate(AgentRunStopReason.DEADLINE).ofAnotherClaim());
    }

    /** One line of the table: what the change does to the run, or {@code refused}. Times are relative to the change. */
    record LifeCase(String name, Run run, Change change, String after) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static LifeCase row(String name, Run run, Change change, String after) {
        return new LifeCase(name, run, change, after);
    }

    static List<LifeCase> life() {
        var free = requeue(AgentRuns.Charge.FREE, null);
        var charged = requeue(AgentRuns.Charge.SPEND, null);
        var late = endLate(AgentRunStopReason.DEADLINE);
        return List.of(
                row(
                        "a claim leases a due run",
                        queued(REVIEW),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now"),
                row(
                        "a claim leases a turn for less time",
                        queued(TURN),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+1m startedAt=now"),
                row(
                        "a claim leases a server run until its deadline",
                        queued(ANSWER).deadline(minutes(2)),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+2m startedAt=now"),
                row(
                        "a claim leases a review past its deadline",
                        queued(REVIEW).deadline(minutes(2)),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now"),
                row(
                        "a later claim keeps the first start and the attempts",
                        queued(REVIEW).claimed(2).attempt(1),
                        claim(),
                        "state=LEASED epoch=3 leasedUntil=+5m"),
                row(
                        "a run is due at its time",
                        queued(REVIEW).due(minutes(0)),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now"),
                row("no claim takes a run before it is due", queued(REVIEW).due(minutes(1)), claim(), "refused"),
                row(
                        "a deferral ends at its time",
                        queued(REVIEW).deferred(minutes(0)),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now deferredUntil=none"),
                row("no claim takes a deferred run", queued(REVIEW).deferred(minutes(1)), claim(), "refused"),
                row(
                        "a claim ends the hold of a due run",
                        queued(REVIEW).held(AgentRunHold.SOURCE),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now hold=none"),
                row("no claim takes a run at its deadline", queued(REVIEW).deadline(minutes(0)), claim(), "refused"),
                row(
                        "no claim takes a run that waited its bound",
                        queued(REVIEW).due(minutes(-5)).within(minutes(5)),
                        claim(),
                        "refused"),
                row(
                        "a claim takes a run within its bound",
                        queued(REVIEW).due(minutes(-5)).within(minutes(6)),
                        claim(),
                        "state=LEASED epoch=1 leasedUntil=+5m startedAt=now"),
                row("no claim takes a leased run", leased(REVIEW), claim(), "refused"),
                row("no claim takes an ended run", ended(REVIEW), claim(), "refused"),
                row("a holder renews", leased(REVIEW), renew(), "leasedUntil=+5m"),
                row("a turn's holder renews for less time", leased(TURN).lease(DELAY), renew(), "leasedUntil=+1m"),
                row(
                        "a server run renews until its deadline",
                        leased(FEEDBACK).deadline(minutes(3)),
                        renew(),
                        "leasedUntil=+3m"),
                row("nobody renews a lease that ended now", leased(REVIEW).lease(minutes(0)), renew(), "refused"),
                row("nobody renews at the deadline", leased(REVIEW).deadline(minutes(0)), renew(), "refused"),
                row("nobody renews another claim", leased(REVIEW), renew().ofAnotherClaim(), "refused"),
                row(
                        "a free requeue spends no attempt",
                        leased(REVIEW),
                        free,
                        "state=QUEUED availableAt=+30s leasedUntil=none"),
                row(
                        "a charged requeue spends one attempt",
                        leased(REVIEW),
                        charged,
                        "state=QUEUED attempt=1 availableAt=+30s leasedUntil=none"),
                row(
                        "a requeue can hold the run",
                        leased(REVIEW),
                        requeue(AgentRuns.Charge.FREE, AgentRunHold.BUDGET),
                        "state=QUEUED availableAt=+30s leasedUntil=none hold=BUDGET"),
                row(
                        "a requeue clears the deadline of a review",
                        leased(REVIEW).deadline(minutes(20)),
                        free,
                        "state=QUEUED availableAt=+30s deadline=none leasedUntil=none"),
                row(
                        "a requeue clears the deadline of a turn",
                        leased(TURN).deadline(minutes(20)),
                        free,
                        "state=QUEUED availableAt=+30s deadline=none leasedUntil=none"),
                row(
                        "a requeue keeps the deadline of a report draft",
                        leased(DRAFT_REPORT),
                        free,
                        "state=QUEUED availableAt=+30s leasedUntil=none"),
                row(
                        "a requeue keeps the deadline of a server run",
                        leased(ANSWER),
                        free,
                        "state=QUEUED availableAt=+30s leasedUntil=none"),
                row(
                        "a holder requeues after its lease expired",
                        leased(REVIEW).lease(minutes(-1)),
                        free,
                        "state=QUEUED availableAt=+30s leasedUntil=none"),
                row("nobody requeues another claim", leased(REVIEW), charged.ofAnotherClaim(), "refused"),
                row("nobody requeues a queued run", queued(REVIEW).claimed(1), charged, "refused"),
                row(
                        "a deferral keeps the run due",
                        leased(REVIEW).deadline(minutes(20)),
                        defer(null),
                        "state=QUEUED deadline=none leasedUntil=none deferredUntil=+5s"),
                row(
                        "a deferral keeps the deadline of a report draft",
                        leased(DRAFT_REPORT),
                        defer(null),
                        "state=QUEUED leasedUntil=none deferredUntil=+5s"),
                row(
                        "a deferral can hold the run",
                        leased(REVIEW),
                        defer(AgentRunHold.MODEL_POOL),
                        "state=QUEUED leasedUntil=none hold=MODEL_POOL deferredUntil=+5s"),
                row("nobody defers another claim", leased(REVIEW), defer(null).ofAnotherClaim(), "refused"),
                row(
                        "a hold moves a queued run",
                        queued(REVIEW).deadline(minutes(20)),
                        hold(AgentRunHold.BUDGET),
                        "availableAt=+30s hold=BUDGET"),
                row("nobody holds a leased run", leased(REVIEW), hold(AgentRunHold.BUDGET), "refused"),
                row("nobody holds an ended run", ended(REVIEW), hold(AgentRunHold.BUDGET), "refused"),
                row(
                        "a release offers a held run now",
                        queued(REVIEW).due(minutes(20)).held(AgentRunHold.BUDGET),
                        release(AgentRunHold.BUDGET),
                        "availableAt=now hold=none"),
                row(
                        "a release leaves another hold",
                        queued(REVIEW).due(minutes(20)).held(AgentRunHold.SOURCE),
                        release(AgentRunHold.BUDGET),
                        "refused"),
                row(
                        "a release leaves a backoff",
                        queued(REVIEW).due(minutes(20)),
                        release(AgentRunHold.BUDGET),
                        "refused"),
                row(
                        "a release keeps the deferral",
                        queued(REVIEW)
                                .due(minutes(20))
                                .held(AgentRunHold.BUDGET)
                                .deferred(minutes(1)),
                        release(AgentRunHold.BUDGET),
                        "availableAt=now hold=none"),
                row(
                        "a release leaves a server run",
                        queued(FEEDBACK).due(minutes(20)).held(AgentRunHold.BUDGET),
                        release(AgentRunHold.BUDGET),
                        "refused"),
                row(
                        "a holder ends its run",
                        leased(REVIEW),
                        end(),
                        "state=ENDED leasedUntil=none stopReason=COMPLETED"),
                row(
                        "a holder ends its run after the lease expired",
                        leased(REVIEW).lease(minutes(-1)),
                        end(),
                        "state=ENDED leasedUntil=none stopReason=COMPLETED"),
                row("nobody ends another claim", leased(REVIEW), end().ofAnotherClaim(), "refused"),
                row("no holder ends a queued run", queued(REVIEW).claimed(1), end(), "refused"),
                row(
                        "a cancel ends a waiting run",
                        queued(REVIEW).held(AgentRunHold.MODEL_POOL).deferred(minutes(1)),
                        cancel(),
                        "state=ENDED hold=none deferredUntil=none stopReason=CANCELLED"),
                row(
                        "a cancel ends a leased run and spends no attempt",
                        leased(REVIEW),
                        cancel(),
                        "state=ENDED leasedUntil=none stopReason=CANCELLED"),
                row("a cancel changes no ended run", ended(REVIEW), cancel(), "refused"),
                row("a deadline is set", queued(REVIEW), endBy(minutes(20)), "deadline=+20m"),
                row(
                        "a deadline moves earlier",
                        leased(REVIEW).deadline(minutes(30)),
                        endBy(minutes(20)),
                        "deadline=+20m"),
                row(
                        "a deadline never moves later",
                        leased(REVIEW).deadline(minutes(10)),
                        endBy(minutes(20)),
                        "unchanged"),
                row("a deadline does not cut the lease of a sandbox", leased(REVIEW), endBy(DELAY), "deadline=+30s"),
                row(
                        "a deadline cuts the lease of the server",
                        leased(ANSWER),
                        endBy(DELAY),
                        "deadline=+30s leasedUntil=+30s"),
                row("a deadline changes no ended run", ended(REVIEW), endBy(DELAY), "refused"),
                row("a holder limits its run", leased(REVIEW), limit(minutes(20)), "deadline=+20m"),
                row(
                        "nobody limits another claim",
                        leased(REVIEW),
                        limit(minutes(20)).ofAnotherClaim(),
                        "refused"),
                row("nobody limits a queued run", queued(REVIEW).claimed(1), limit(minutes(20)), "refused"),
                row(
                        "the reaper takes back a lost lease",
                        leased(REVIEW).deadline(minutes(20)).lease(minutes(-1)),
                        takeBack(),
                        "state=QUEUED attempt=1 availableAt=+30s deadline=none leasedUntil=none"),
                row(
                        "a report draft that is taken back keeps its deadline",
                        leased(DRAFT_REPORT).lease(minutes(-1)),
                        takeBack(),
                        "state=QUEUED attempt=1 availableAt=+30s leasedUntil=none"),
                row(
                        "a server run that is taken back keeps its deadline",
                        leased(ANSWER).lease(minutes(-1)),
                        takeBack(),
                        "state=QUEUED attempt=1 availableAt=+30s leasedUntil=none"),
                row("the reaper leaves a live lease", leased(REVIEW), takeBack(), "refused"),
                row(
                        "the reaper queues no run past its deadline",
                        leased(REVIEW).deadline(minutes(-1)).lease(minutes(-1)),
                        takeBack(),
                        "refused"),
                row(
                        "the reaper leaves another claim",
                        leased(REVIEW).lease(minutes(-1)),
                        takeBack().ofAnotherClaim(),
                        "refused"),
                row(
                        "a new run replaces a lost one",
                        leased(REVIEW).lease(minutes(-1)),
                        replace(),
                        "state=ENDED attempt=1 leasedUntil=none stopReason=CANCELLED"),
                row("nothing replaces a live lease", leased(REVIEW), replace(), "refused"),
                row(
                        "nothing replaces another claim",
                        leased(REVIEW).lease(minutes(-1)),
                        replace().ofAnotherClaim(),
                        "refused"),
                row(
                        "the deadline ends a leased run",
                        leased(REVIEW).deadline(minutes(0)),
                        late,
                        "state=ENDED attempt=1 leasedUntil=none stopReason=DEADLINE"),
                row(
                        "the deadline ends a waiting run and spends no attempt",
                        queued(TURN).deadline(minutes(0)).deferred(minutes(1)),
                        late,
                        "state=ENDED deferredUntil=none stopReason=DEADLINE"),
                row(
                        "too many lost leases end a run",
                        leased(REVIEW).lease(minutes(-1)),
                        endLate(AgentRunStopReason.ATTEMPTS_EXHAUSTED),
                        "state=ENDED attempt=1 leasedUntil=none stopReason=ATTEMPTS_EXHAUSTED"),
                row(
                        "the start bound ends a waiting run",
                        queued(TURN).due(minutes(-5)).within(minutes(5)),
                        endLate(AgentRunStopReason.NOT_STARTED),
                        "state=ENDED stopReason=NOT_STARTED"),
                row(
                        "a run within its bounds goes on waiting",
                        queued(TURN).due(minutes(-5)).within(minutes(6)).deadline(minutes(1)),
                        late,
                        "refused"),
                row(
                        "a run with a live lease before its deadline goes on",
                        leased(REVIEW).deadline(minutes(1)),
                        late,
                        "refused"),
                row(
                        "the reaper does not end another claim",
                        leased(REVIEW).lease(minutes(-1)),
                        late.ofAnotherClaim(),
                        "refused"),
                row("an ended run is final", ended(REVIEW), late, "refused"));
    }

    /** How a composition's own run differs from every other kind. */
    static List<LifeCase> lifeOfAComposition() {
        return List.of(
                row(
                        "a requeue keeps the deadline of a composition",
                        leased(REVIEW_COMPOSE).deadline(minutes(20)),
                        requeue(AgentRuns.Charge.FREE, null),
                        "state=QUEUED availableAt=+30s leasedUntil=none"),
                row(
                        "a deferral keeps the deadline of a composition",
                        leased(REVIEW_COMPOSE).deadline(minutes(20)),
                        defer(null),
                        "state=QUEUED leasedUntil=none deferredUntil=+5s"),
                row(
                        "a composition that is taken back loses its deadline",
                        leased(REVIEW_COMPOSE).deadline(minutes(20)).lease(minutes(-1)),
                        takeBack(),
                        "state=QUEUED attempt=1 availableAt=+30s deadline=none leasedUntil=none"));
    }

    /** The values of a run by name, in the order of the record. */
    static Map<String, @Nullable Object> values(AgentRunLife life) {
        Map<String, @Nullable Object> values = new LinkedHashMap<>();
        for (var component : AgentRunLife.class.getRecordComponents()) {
            try {
                values.put(component.getName(), component.getAccessor().invoke(life));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return values;
    }

    /** Runs of each of the {@link #KINDS} in every state, with limits that are passed, ahead or absent. */
    static List<Run> everyRun() {
        List<Run> runs = new ArrayList<>();
        for (AgentRunKind kind : KINDS) {
            runs.addAll(List.of(
                    queued(kind).claimed(1),
                    queued(kind).claimed(1).due(minutes(10)),
                    queued(kind).claimed(1).due(minutes(10)).held(AgentRunHold.BUDGET),
                    queued(kind).claimed(1).deferred(minutes(1)),
                    queued(kind).claimed(1).deadline(minutes(-1)),
                    queued(kind).claimed(1).deadline(minutes(60)),
                    queued(kind).claimed(1).due(minutes(-10)).within(minutes(5)),
                    queued(kind).claimed(1).due(minutes(-10)).within(minutes(60))));
            for (int lease : List.of(-1, 1))
                for (var deadline : deadlines(kind)) {
                    Run run = leased(kind).lease(minutes(lease));
                    deadline.ifPresent(run::deadline);
                    // The lease of a server run never passes its deadline.
                    if (!run.at(Instant.EPOCH).heldByServer()
                            || deadline.orElseThrow().compareTo(minutes(lease)) >= 0) runs.add(run);
                }
            runs.add(ended(kind));
        }
        return runs;
    }

    /** Due runs of each of the {@link #KINDS} that waited for a hold and a deferral, which a claim takes now. */
    static List<Run> waitingRuns() {
        return KINDS.stream()
                .map(kind -> queued(kind).held(AgentRunHold.MODEL_POOL).deferred(minutes(-1)))
                .toList();
    }

    /** Report drafts and server runs always have a deadline. */
    private static List<Optional<Duration>> deadlines(AgentRunKind kind) {
        var passedAndAhead = List.of(Optional.of(minutes(-1)), Optional.of(minutes(60)));
        if (bounded(kind)) return passedAndAhead;
        return List.of(Optional.empty(), passedAndAhead.getFirst(), passedAndAhead.getLast());
    }

    private static boolean bounded(AgentRunKind kind) {
        return kind == DRAFT_REPORT || kind == ANSWER || kind == FEEDBACK;
    }

    // The order of waiting runs

    /** A queue, and the runs that the claim takes from it, in its order. */
    record OrderCase(String name, List<Run> offered, List<Run> others) {
        List<AgentRunOrder.Entry> queue(Instant now, Workspaces workspaces) {
            List<AgentRunOrder.Entry> queue = new ArrayList<>();
            // Backwards, so that the order of the list is not the order of the claim.
            for (Run run : offered.reversed()) queue.add(run.entry(now, workspaces));
            for (Run run : others) queue.add(run.entry(now, workspaces));
            return queue;
        }

        /** Adds runs that the claim does not take now. */
        OrderCase with(Run... more) {
            return new OrderCase(name, offered, List.of(more));
        }

        List<UUID> ids() {
            return offered.stream().map(run -> run.id).toList();
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Two active workspaces and a suspended one. */
    record Workspaces(long first, long second, long suspended) {
        private long id(int number) {
            return switch (number) {
                case 0 -> AgentRunRef.INSTANCE_SCOPE;
                case 1 -> first;
                case 2 -> second;
                default -> suspended;
            };
        }
    }

    private static OrderCase order(String name, Run... offered) {
        return new OrderCase(name, List.of(offered), List.of());
    }

    static List<OrderCase> order() {
        return List.of(
                order("a question goes before a review", question(), eventReview()),
                order(
                        "a requested review goes before an older event review",
                        requestedReview(),
                        eventReview().created(minutes(-9))),
                order(
                        "an event review goes before an older scheduled review",
                        eventReview(),
                        scheduledReview().created(minutes(-9))),
                order(
                        "the newest event goes first",
                        eventReview().submitted(minutes(-1)),
                        eventReview().submitted(minutes(-3)),
                        eventReview().submitted(minutes(-9))),
                order(
                        "the retry of a new event goes before the first try of an old one",
                        eventReview()
                                .submitted(minutes(-3))
                                .created(minutes(-3))
                                .due(minutes(-1)),
                        eventReview().submitted(minutes(-9)).created(minutes(-9))),
                order(
                        "an event review without its job goes last",
                        eventReview(),
                        eventReview().submitted(null)),
                order(
                        "a scheduled review that rose stays behind an event review",
                        eventReview(),
                        scheduledReview().created(minutes(-60))),
                order(
                                "a scheduled review that waited rises before one that did not",
                                scheduledReview().created(minutes(-10)),
                                scheduledReview().created(minutes(-9)).in(2))
                        .with(running(1)),
                order(
                        "a retry of a scheduled review waits behind a first try that was ready earlier",
                        scheduledReview().created(minutes(-5)),
                        scheduledReview().created(minutes(-9)).due(minutes(-1))),
                order(
                        "a report draft waits from the end of its deferral",
                        draft().created(minutes(-5)),
                        draft().created(minutes(-9)).deferred(minutes(-1))),
                order(
                        "a retry of a turn keeps the time of its question",
                        question().created(minutes(-9)).due(minutes(-1)),
                        question().created(minutes(-5))),
                order(
                                "the workspace with the fewest leased runs goes first",
                                eventReview().in(2).submitted(minutes(-9)),
                                eventReview().submitted(minutes(-1)))
                        .with(running(1)),
                order(
                                "a run of the server counts as a leased run",
                                eventReview().in(2).submitted(minutes(-9)),
                                eventReview().submitted(minutes(-1)))
                        .with(leased(ANSWER)),
                order(
                                "a better band goes before a workspace with fewer leased runs",
                                question(),
                                eventReview().in(2))
                        .with(running(1)),
                order(
                        "equal runs go by the bytes of their id",
                        question().id("7f000000-0000-4000-8000-000000000000"),
                        question().id("80000000-0000-4000-8000-000000000000")),
                order(
                                "the first question of a conversation goes first, also when it was queued later",
                                question().on("conversation:a").asked(1).created(minutes(-1)))
                        .with(question().on("conversation:a").asked(2).created(minutes(-9))),
                order(
                                "the oldest run of a subject goes first",
                                eventReview().on("review:a").created(minutes(-9)))
                        .with(eventReview().on("review:a").created(minutes(-1))),
                order("a run waits while an earlier run of its subject is not due")
                        .with(
                                eventReview()
                                        .on("review:a")
                                        .created(minutes(-9))
                                        .due(minutes(9)),
                                eventReview().on("review:a").created(minutes(-1))),
                order("a run waits while a run of its subject is leased")
                        .with(running(1).on("review:a"), eventReview().on("review:a")),
                order("an ended run holds nobody back", eventReview().on("review:a"))
                        .with(ended(REVIEW).on("review:a").created(minutes(-9))),
                order(
                        "the same key in another workspace is another subject",
                        eventReview().on("review:a").submitted(minutes(-1)),
                        eventReview().on("review:a").in(2).submitted(minutes(-2))),
                order("a suspended workspace offers nothing").with(question().in(3)),
                order("a sandbox gets no run of the server").with(queued(ANSWER), queued(FEEDBACK)),
                order("a run that no claim may take is not offered")
                        .with(
                                question().due(minutes(1)),
                                question().deferred(minutes(1)),
                                question().deadline(minutes(-1)),
                                question().due(minutes(-5)).within(minutes(4))));
    }

    /** The composition of a review counts as work of the batch band that is no review. */
    static List<OrderCase> orderOfAComposition() {
        return List.of(order(
                "a composition goes before an event review",
                queued(REVIEW_COMPOSE).created(minutes(-1)),
                eventReview()));
    }

    /** The leased retry of a review, a first try of another review, and whether the first try is ahead of the retry. */
    record RetryCase(String name, Run retry, Run first, boolean ahead) {}

    static List<RetryCase> retries() {
        return List.of(
                new RetryCase(
                        "a first try that was ready before the retry",
                        scheduledReview().created(minutes(-9)).due(minutes(-1)).lease(minutes(1)),
                        scheduledReview().created(minutes(-5)),
                        true),
                new RetryCase(
                        "a first try that was held until after the retry was ready",
                        scheduledReview().created(minutes(-9)).due(minutes(-5)).lease(minutes(1)),
                        scheduledReview().created(minutes(-8)).due(minutes(-1)),
                        false),
                new RetryCase(
                        "a first try in a better band that is not due yet",
                        scheduledReview().created(minutes(-9)).due(minutes(-5)).lease(minutes(1)),
                        requestedReview().created(minutes(-8)).due(minutes(10)),
                        false));
    }

    /**
     * A random queue: ties, retries, deferrals, holds, limits, leased subjects and a suspended workspace. Every time is
     * half a minute away from a full minute, so no limit and no step of ageing passes while a test reads the queue.
     */
    static List<Run> queue(long seed) {
        var random = new Random(seed);
        List<Run> queue = new ArrayList<>();
        Set<String> leased = new HashSet<>();
        Map<String, Integer> questions = new HashMap<>();
        int size = 4 + random.nextInt(12);
        for (int i = 0; i < size; i++) {
            AgentRunKind kind = List.of(
                            REVIEW,
                            REVIEW,
                            REVIEW,
                            REVIEW,
                            REVIEW,
                            REVIEW_COMPOSE,
                            TURN,
                            TURN,
                            DRAFT_REPORT,
                            ANSWER,
                            FEEDBACK)
                    .get(random.nextInt(11));
            Run run = queued(kind).id(new UUID(random.nextLong(), random.nextLong()).toString());
            run.band = List.of(INTERACTIVE, BATCH, BACKGROUND).get(random.nextInt(3));
            run.workspace = kind == DRAFT_REPORT ? 0 : random.nextInt(8) == 0 ? 3 : 1 + random.nextInt(2);
            int number = random.nextInt(6);
            run.subject = switch (kind) {
                case DRAFT_REPORT -> "draft:" + new UUID(0, number) + ":1";
                case TURN, ANSWER -> "conversation:" + number;
                default -> "review:" + number;
            };
            Duration created = pick(random, -1, -3, -3, -5, -9, -14, -25, -45);
            run.created(created).submitted(created);
            // The due time of a retry can differ from the time it was queued, and so can that of a held first try.
            if (random.nextInt(3) == 0) run.due(pick(random, -1, -3, -8, -12, 7));
            if (random.nextInt(4) == 0) run.claimed(1).attempt(random.nextInt(3));
            if (random.nextInt(6) == 0) run.deferred(pick(random, -1, -6, 1));
            if (random.nextInt(4) == 0) run.within(minutes(random.nextBoolean() ? 6 : 60));
            if (random.nextInt(4) == 0) run.deadline(pick(random, -1, 30));
            if (random.nextInt(8) == 0) run.held(AgentRunHold.MODEL_POOL);
            if (random.nextInt(8) == 0) run.submitted(null);
            if (kind == TURN && random.nextInt(4) > 0)
                run.asked(questions.merge(run.workspace + run.subject, 1 + random.nextInt(3), Integer::sum));
            int state = random.nextInt(10);
            if (state == 0) run.end();
            else if (state < 4 && leased.add(run.workspace + run.subject)) run.lease(pick(random, -1, 3));
            queue.add(run);
        }
        return queue;
    }

    private static Duration pick(Random random, int... minutes) {
        int at = minutes[random.nextInt(minutes.length)];
        return minutes(at).plusSeconds(at < 0 ? -30 : 30);
    }

    // Runs, written in times relative to one moment

    static Run queued(AgentRunKind kind) {
        return new Run(kind);
    }

    static Run leased(AgentRunKind kind) {
        return new Run(kind).lease(minutes(1));
    }

    static Run ended(AgentRunKind kind) {
        return new Run(kind).end();
    }

    private static Run question() {
        return queued(TURN).band(INTERACTIVE);
    }

    private static Run requestedReview() {
        return queued(REVIEW).band(INTERACTIVE);
    }

    private static Run eventReview() {
        return queued(REVIEW).band(BATCH);
    }

    private static Run scheduledReview() {
        return queued(REVIEW).band(BACKGROUND);
    }

    private static Run draft() {
        return queued(DRAFT_REPORT).band(BACKGROUND);
    }

    private static Run running(int workspace) {
        return leased(REVIEW).in(workspace);
    }

    /** A run that was queued and due five minutes ago, in a subject of its own. */
    static final class Run {
        private final AgentRunKind kind;
        private UUID id = UUID.randomUUID();
        private int workspace;
        private String subject;
        private AgentRunBand band = BATCH;
        private Duration created = minutes(-5);
        private @Nullable Duration submitted = minutes(-5);
        private @Nullable Long question;
        private AgentRunState state = AgentRunState.QUEUED;
        private int attempt;
        private int epoch;
        private @Nullable Duration due;
        private @Nullable Duration within;
        private @Nullable Duration deadline;
        private @Nullable Duration leasedUntil;
        private @Nullable AgentRunHold hold;
        private @Nullable Duration deferred;

        private Run(AgentRunKind kind) {
            this.kind = kind;
            workspace = kind == DRAFT_REPORT ? 0 : 1;
            subject = (kind == DRAFT_REPORT ? "draft:" : "subject:") + UUID.randomUUID() + ":1";
            deadline = bounded(kind) ? minutes(60) : null;
        }

        Run id(String text) {
            id = UUID.fromString(text);
            return this;
        }

        Run in(int number) {
            workspace = number;
            return this;
        }

        Run on(String key) {
            subject = key;
            return this;
        }

        Run band(AgentRunBand value) {
            band = value;
            return this;
        }

        /** Without {@link #due}, the run is due since it was queued. */
        Run created(Duration in) {
            created = in;
            return this;
        }

        Run submitted(@Nullable Duration in) {
            submitted = in;
            return this;
        }

        Run asked(long place) {
            question = place;
            return this;
        }

        Run due(Duration in) {
            due = in;
            return this;
        }

        Run within(Duration bound) {
            within = bound;
            return this;
        }

        Run deadline(Duration in) {
            deadline = in;
            return this;
        }

        Run deferred(Duration in) {
            deferred = in;
            return this;
        }

        Run held(AgentRunHold reason) {
            hold = reason;
            return this;
        }

        Run attempt(int spent) {
            attempt = spent;
            return this;
        }

        Run claimed(int times) {
            epoch = times;
            return this;
        }

        Run lease(Duration in) {
            state = AgentRunState.LEASED;
            epoch = Math.max(1, epoch);
            leasedUntil = in;
            hold = null;
            deferred = null;
            return this;
        }

        Run end() {
            state = AgentRunState.ENDED;
            epoch = Math.max(1, epoch);
            hold = null;
            deferred = null;
            return this;
        }

        AgentRunLife at(Instant now) {
            return new AgentRunLife(
                    kind,
                    state,
                    attempt,
                    epoch,
                    now.plus(due == null ? created : due),
                    within,
                    at(now, deadline),
                    at(now, leasedUntil),
                    epoch == 0 ? null : now.minus(minutes(30)),
                    hold,
                    at(now, deferred),
                    state == AgentRunState.ENDED ? AgentRunStopReason.COMPLETED : null);
        }

        AgentRunOrder.Entry entry(Instant now, Workspaces workspaces) {
            return new AgentRunOrder.Entry(
                    id,
                    workspaces.id(workspace),
                    workspace != 3,
                    subject,
                    band,
                    now.plus(created),
                    kind == TURN ? question : null,
                    kind == REVIEW ? at(now, submitted) : null,
                    at(now));
        }

        private static @Nullable Instant at(Instant now, @Nullable Duration in) {
            return in == null ? null : now.plus(in);
        }

        @Override
        public String toString() {
            return at(Instant.EPOCH).toString();
        }
    }

    /** The text of a time relative to the moment of a change: {@code now}, {@code +30s} or {@code -5m}. */
    static String offset(Duration in) {
        if (in.isZero()) return "now";
        String text = in.abs().toString().substring("PT".length()).toLowerCase(Locale.ROOT);
        return (in.isNegative() ? "-" : "+") + text;
    }
}
