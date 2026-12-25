package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.Clock;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two hours of one busy installation, a minute at a time: 5,000 scheduled reviews wait, and event reviews and questions
 * keep arriving. The reviews start in the claim order of the product. The capacity is small: five reviews and three
 * questions at once. Time passes because each step moves every waiting run one minute into the past, so only the queue
 * is measured: no sandbox starts and no model pool holds a review. Questions have a capacity of their own, as in the
 * product, so their waits show that the backlog takes none of it. Only the reviews compete in one order.
 */
class AgentRunQueueReplayIntegrationTest extends BaseIntegrationTest {

    private static final int WORKSPACES = 10;
    private static final int SCHEDULED = 5_000;
    private static final int MINUTES = 120;
    private static final int REVIEWS_AT_ONCE = 5;
    private static final int TURNS_AT_ONCE = 3;
    private static final int REVIEW_MINUTES = 13;
    /** One event review in this many minutes takes 87 % of the review capacity. */
    private static final int EVENT_EVERY_MINUTES = 3;

    /** The last event leaves two review lengths to start in, so an event does not count as late only because the replay ends soon after it. */
    private static final int LAST_EVENT_MINUTE = MINUTES - 2 * REVIEW_MINUTES;

    private static final int QUESTIONS_PER_MINUTE = 2;

    private record Work(AgentRunLease lease, int endsAt) {}

    @Autowired
    private AgentRunRepository repository;

    @Autowired
    private AgentRuns bean;

    @Autowired
    private AuthorityGenerations generations;

    @Autowired
    private Members members;

    @Autowired
    private AgentRunTiming timing;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    /** Its step is how long a histogram keeps a wait, and the replay must not outlive its first ones. */
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry(
            new SimpleConfig() {
                @Override
                public @Nullable String get(String key) {
                    return null;
                }

                @Override
                public Duration step() {
                    return Duration.ofHours(1);
                }
            },
            Clock.SYSTEM);

    private final List<Long> tenants = new ArrayList<>();
    private final List<Work> working = new ArrayList<>();
    private AgentRuns runs;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        runs = new AgentRuns(
                repository, bean.capacity(), meters, generations, members, timing, List.of(new AnswerOwner()));
        for (int i = 0; i < WORKSPACES; i++) tenants.add(tenant());
    }

    @Test
    void shouldStartEventReviewsInTimeBehindALongScheduledBacklogAndShowWhatStillWaits() {
        for (long tenant : tenants)
            transactions.executeWithoutResult(status -> {
                for (int i = 0; i < SCHEDULED / WORKSPACES; i++)
                    enqueue(tenant, AgentRunKind.REVIEW, AgentRunBand.BACKGROUND, "review:");
            });
        int events = 0;
        for (int minute = 0; minute < MINUTES; minute++) {
            endWork(minute);
            if (minute <= LAST_EVENT_MINUTE && minute % EVENT_EVERY_MINUTES == 0) {
                long tenant = tenants.get(events++ % WORKSPACES);
                transactions.executeWithoutResult(
                        status -> enqueue(tenant, AgentRunKind.REVIEW, AgentRunBand.BATCH, "review:"));
            }
            for (int i = 0; i < QUESTIONS_PER_MINUTE; i++) {
                long tenant = tenants.get((minute + i) % WORKSPACES);
                transactions.executeWithoutResult(
                        status -> enqueue(tenant, AgentRunKind.TURN, AgentRunBand.INTERACTIVE, "conversation:"));
                startAnswer(ask(tenant), minute);
            }
            startTurns(minute);
            startReviews(minute);
            passAMinute();
        }

        int questions = MINUTES * QUESTIONS_PER_MINUTE;
        assertStartedWithin(AgentRunKind.TURN, AgentRunBand.INTERACTIVE, questions, Duration.ofMinutes(1));
        assertStartedWithin(AgentRunKind.ANSWER, AgentRunBand.INTERACTIVE, questions, Duration.ofMinutes(1));
        assertStartedWithin(AgentRunKind.REVIEW, AgentRunBand.BATCH, events, Duration.ofHours(1));
        assertThat(claimWait(AgentRunKind.REVIEW, AgentRunBand.BACKGROUND).count())
                .as("the capacity that fresh work leaves goes to scheduled work")
                .isPositive();

        // Nothing claims this one, so no claim wait can ever count it.
        AgentRunRef forgotten = ask(tenants.getFirst());
        passAMinute();
        passAMinute();
        new AgentRunSampler(repository, meters, timing).sample();

        assertThat(oldestDue(AgentRunKind.ANSWER, AgentRunBand.INTERACTIVE))
                .as("the age of %s, past the minute of the alert", forgotten.id())
                .isGreaterThanOrEqualTo(120);
        assertThat(claimWait(AgentRunKind.ANSWER, AgentRunBand.INTERACTIVE).count())
                .isEqualTo(questions);
        assertThat(oldestDue(AgentRunKind.TURN, AgentRunBand.INTERACTIVE)).isZero();
        assertThat(oldestDue(AgentRunKind.REVIEW, AgentRunBand.BATCH)).isLessThan(3600);
        assertThat(oldestDue(AgentRunKind.REVIEW, AgentRunBand.BACKGROUND))
                .as("the rest of the backlog waits since the start")
                .isGreaterThanOrEqualTo(MINUTES * 60);
    }

    /** At least 95 % of the runs that arrived were claimed within {@code limit}; one that still waits counts as late. */
    private void assertStartedWithin(AgentRunKind kind, AgentRunBand band, int arrived, Duration limit) {
        double inTime = Arrays.stream(claimWait(kind, band).takeSnapshot().histogramCounts())
                .filter(bucket -> bucket.bucket(TimeUnit.SECONDS) == limit.toSeconds())
                .findFirst()
                .orElseThrow()
                .count();
        assertThat(inTime / arrived)
                .as("%s: %s of %s started within %s", kind, inTime, arrived, limit)
                .isGreaterThanOrEqualTo(0.95);
    }

    /** As the sandbox dispatch and its sandboxes do: read the due runs in the claim order, then claim each subject. */
    private void startReviews(int minute) {
        int free = REVIEWS_AT_ONCE - leased(AgentRunKind.REVIEW);
        if (free <= 0) return;
        var kinds = Set.of(AgentRunKind.REVIEW);
        for (AgentRuns.DueRun due : runs.due(kinds, 0, free))
            start(
                    () -> runs.claimSubject(due.run().workspaceId(), due.concurrencyKey(), kinds),
                    minute + REVIEW_MINUTES);
    }

    private void startTurns(int minute) {
        boolean started = true;
        while (started) started = start(() -> runs.claimCapped(AgentRunKind.TURN, TURNS_AT_ONCE), minute + 1);
    }

    private void startAnswer(AgentRunRef answer, int minute) {
        start(() -> runs.claimServer(answer), minute + 1);
    }

    private boolean start(Supplier<Optional<AgentRunLease>> claim, int endsAt) {
        Optional<AgentRunLease> lease = Objects.requireNonNull(transactions.execute(status -> claim.get()));
        lease.ifPresent(granted -> working.add(new Work(granted, endsAt)));
        return lease.isPresent();
    }

    private void endWork(int minute) {
        for (Work work : List.copyOf(working)) {
            if (work.endsAt() > minute) continue;
            transactions.executeWithoutResult(
                    status -> assertThat(runs.end(work.lease().fence(), AgentRunStopReason.COMPLETED))
                            .isEqualTo(AgentRuns.EndOutcome.ENDED));
            working.remove(work);
        }
    }

    private int leased(AgentRunKind kind) {
        return (int)
                working.stream().filter(work -> work.lease().kind() == kind).count();
    }

    private void passAMinute() {
        jdbc.update("UPDATE agent_run SET available_at = available_at - interval '1 minute' WHERE state = 'QUEUED'");
    }

    private AgentRunRef enqueue(long tenant, AgentRunKind kind, AgentRunBand band, String subject) {
        return runs.enqueue(tenant, kind, band, subject + UUID.randomUUID(), null);
    }

    private AgentRunRef ask(long tenant) {
        return Objects.requireNonNull(transactions.execute(status -> runs.enqueueServer(
                new RunScope.Workspace(tenant),
                AgentRunKind.ANSWER,
                AgentRunBand.INTERACTIVE,
                "place:" + UUID.randomUUID(),
                Instant.now().plus(Duration.ofHours(1)))));
    }

    private Timer claimWait(AgentRunKind kind, AgentRunBand band) {
        return meters.get(AgentMetrics.AGENT_RUN_CLAIM_WAIT)
                .tag("kind", AgentRuns.tag(kind))
                .tag("band", AgentRuns.tag(band))
                .timer();
    }

    private double oldestDue(AgentRunKind kind, AgentRunBand band) {
        return meters.get(AgentMetrics.AGENT_RUN_OLDEST_DUE_AGE_SECONDS)
                .tag("kind", AgentRuns.tag(kind))
                .tag("band", AgentRuns.tag(band))
                .gauge()
                .value();
    }

    /** Practices are on, because a run that serves nobody goes on only as a review. */
    private long tenant() {
        var tenant = TestEntities.activeWorkspace("replay-" + UUID.randomUUID());
        tenant.getFeatures().setPracticesEnabled(true);
        return workspaces.save(tenant).getId();
    }

    /** The replay is the only writer of its answers, so their owner lock is always held. */
    private static final class AnswerOwner implements WorkspaceRunHandler {
        @Override
        public AgentRunKind kind() {
            return AgentRunKind.ANSWER;
        }

        @Override
        public int retries() {
            return 2;
        }

        @Override
        public void lock(AgentRunRef run) {}

        @Override
        public void requireLocked(AgentRunRef run) {}

        /** The queue is measured, not whom it serves. */
        @Override
        public Optional<Members.Work> work(AgentRunRef run) {
            return Optional.of(new Members.Work(
                    run.workspaceId(), new Members.Nobody(), ServingUse.STARTED_REVIEW, Instant.now()));
        }

        @Override
        public LossOutcome lost(AgentRunFence fence) {
            return new Requeue();
        }

        @Override
        public void ended(AgentRunRef run, int lastEpoch, AgentRunStopReason reason) {}
    }
}
