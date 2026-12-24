package de.tum.cit.aet.hephaestus.agentruns.run;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.AGING;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.LEASES;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.SANDBOX;
import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.minutes;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.OrderCase;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.Run;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLife.Time;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Which waiting run is next. {@link AgentRunsIntegrationTest} gives the same queues to the SQL of the claim. */
class AgentRunOrderTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final AgentRunCases.Workspaces WORKSPACES = new AgentRunCases.Workspaces(1, 2, 3);
    private static final int QUEUES = 1000;
    private static final int NEVER = -1;

    @ParameterizedTest
    @MethodSource({
        "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases#order",
        "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases#orderOfAComposition"
    })
    void shouldOfferTheRunsOfAQueueAsItsLineSays(OrderCase line) {
        var queue = line.queue(NOW, WORKSPACES);

        assertThat(AgentRunOrder.offered(queue, SANDBOX, Time.of(NOW), AGING))
                .extracting(AgentRunOrder.Entry::id)
                .isEqualTo(line.ids());
    }

    /**
     * New work and its charged retries need three quarters of the capacity, in bursts. This claims nothing for more
     * work than that: event reviews then go newest first, so an old one can wait until a newer one replaces it.
     */
    @Test
    void shouldStartEachRunWhileLessNewWorkArrivesThanCanBeDone() {
        int waited = 0;
        for (int seed = 0; seed < QUEUES; seed++) {
            var random = new Random(seed);
            var simulation = new Simulation(random, 4);
            int room = 0;
            for (int minute = 0; minute < 90; minute++) {
                room = Math.min(room + 3, 12);
                while (room > 0 && random.nextInt(5) > 0) {
                    Work work = simulation.anyWork();
                    if (work.minutesLeft() > room) break;
                    room -= work.minutesLeft();
                    simulation.arrive(work);
                }
                simulation.minute();
            }
            for (Work work : simulation.arrived) {
                if (work.arrived >= 45) continue;
                assertThat(work.started)
                        .as("seed %d: the start of %s", seed, work.entry)
                        .isNotEqualTo(NEVER);
                if (work.started - work.arrived >= 5) waited++;
            }
        }
        assertThat(waited).as("runs that had to wait for others").isGreaterThan(100);
    }

    /**
     * Older runs that return without end keep every place busy. A scheduled review or a report draft that waits for its
     * first try still gets its turn, because a retry waits from the time it became ready again.
     *
     * <p>This claims nothing for the other runs: a retry of a turn or a composition keeps the time at which it was
     * queued, and a retry of an event review the time of its event.
     */
    @Test
    void shouldStartEachFirstTryWhileOlderRunsRetryWithoutEnd() {
        for (int seed = 0; seed < QUEUES; seed++) {
            int number = seed;
            var random = new Random(seed);
            var simulation = new Simulation(random, 1 + random.nextInt(3));
            AgentRunKind kind = random.nextBoolean() ? AgentRunKind.REVIEW : AgentRunKind.DRAFT_REPORT;
            int retries = simulation.places * (12 + random.nextInt(6));
            for (int i = 0; i < retries; i++)
                simulation.arrive(simulation.waiting(kind, AgentRunBand.BACKGROUND, Work.WITHOUT_END, 1));
            simulation.minute();
            int firstTries = 1 + random.nextInt(4);
            for (int i = 0; i < firstTries; i++) {
                simulation.arrive(simulation.waiting(kind, AgentRunBand.BACKGROUND, 1, 1));
                simulation.minute();
            }
            for (int minute = 0; minute < retries + firstTries + AGING.toMinutes(); minute++) simulation.minute();

            assertThat(simulation.arrived.subList(retries, simulation.arrived.size()))
                    .allSatisfy(work -> assertThat(work.started)
                            .as("seed %d: the start of %s among %d retries", number, work.entry, retries)
                            .isNotEqualTo(NEVER));
        }
    }

    /** Runs that arrive, wait, take a place for some minutes, and end or return. Only the rule decides. */
    private static final class Simulation {
        private final Random random;
        private final int places;
        private final List<Work> arrived = new ArrayList<>();
        private final List<Work> open = new ArrayList<>();
        private int minute;

        Simulation(Random random, int places) {
            this.random = random;
            this.places = places;
        }

        Work anyWork() {
            int tries = random.nextInt(4) == 0 ? 2 + random.nextInt(2) : 1;
            int length = 1 + random.nextInt(2);
            Work work = switch (random.nextInt(10)) {
                case 0, 1 -> waiting(AgentRunKind.TURN, AgentRunBand.INTERACTIVE, tries, 1);
                case 2 -> waiting(AgentRunKind.REVIEW, AgentRunBand.INTERACTIVE, tries, length);
                case 3 -> waiting(AgentRunKind.REVIEW_COMPOSE, AgentRunBand.BATCH, tries, 1);
                case 4 -> waiting(AgentRunKind.DRAFT_REPORT, AgentRunBand.BACKGROUND, tries, 1);
                case 5, 6 -> waiting(AgentRunKind.REVIEW, AgentRunBand.BACKGROUND, tries, length);
                default -> waiting(AgentRunKind.REVIEW, AgentRunBand.BATCH, tries, length);
            };
            work.run.on("subject:" + random.nextInt(40));
            return work;
        }

        Work waiting(AgentRunKind kind, AgentRunBand band, int tries, int length) {
            Run run = AgentRunCases.queued(kind).band(band);
            if (kind != AgentRunKind.DRAFT_REPORT) run.in(1 + random.nextInt(2));
            // Not UUID.randomUUID(), so that a seed always gives the same queue.
            run.id(new UUID(random.nextLong(), random.nextLong()).toString());
            return new Work(run, tries, length);
        }

        void arrive(Work work) {
            work.arrive(minute, now().plusMillis(arrived.size()));
            arrived.add(work);
            open.add(work);
        }

        /** One minute: finished runs leave their place, then the claims fill every free place. */
        void minute() {
            minute++;
            open.removeIf(work -> work.finish(minute, now(), random));
            Time time = Time.of(now());
            for (long free = places - open.stream().filter(Work::running).count(); free > 0; free--) {
                var queue = open.stream().map(Work::entry).toList();
                Optional<UUID> next = AgentRunOrder.offered(queue, SANDBOX, time, AGING).stream()
                        .map(AgentRunOrder.Entry::id)
                        .findFirst();
                if (next.isEmpty()) return;
                open.stream()
                        .filter(work -> work.entry().id().equals(next.get()))
                        .forEach(work -> work.start(minute, time));
            }
        }

        private Instant now() {
            return NOW.plus(minutes(minute));
        }
    }

    /** One piece of work: how often it is tried, how long each try takes, and when it first started. */
    private static final class Work {
        static final int WITHOUT_END = Integer.MAX_VALUE;

        private final Run run;
        private final int length;
        private int tries;
        private int until;
        private int arrived;
        private int started = NEVER;
        private AgentRunOrder.@Nullable Entry entry;

        Work(Run run, int tries, int length) {
            this.run = run;
            this.tries = tries;
            this.length = length;
        }

        int minutesLeft() {
            return tries * length;
        }

        AgentRunOrder.Entry entry() {
            return Objects.requireNonNull(entry);
        }

        boolean running() {
            return entry().life().state() == AgentRunState.LEASED;
        }

        void arrive(int minute, Instant now) {
            arrived = minute;
            entry = run.created(Duration.ZERO).submitted(Duration.ZERO).entry(now, WORKSPACES);
        }

        void start(int minute, Time time) {
            become(entry().life().claim(time, LEASES));
            until = minute + length;
            if (started == NEVER) started = minute;
        }

        /** Whether the last try is over. Every other try returns to the queue when its minutes are over. */
        boolean finish(int minute, Instant now, Random random) {
            if (!running() || until > minute) return false;
            if (tries == 1) return true;
            AgentRunLife life = entry().life();
            if (tries != WITHOUT_END) {
                tries--;
                become(life.requeue(life.epoch(), AgentRuns.Charge.SPEND, now, minutes(random.nextInt(3)), null));
            } else if (life.kind() == AgentRunKind.DRAFT_REPORT && random.nextBoolean()) {
                become(life.defer(life.epoch(), now, AgentRuns.DEFER_WAIT, null));
            } else {
                become(life.requeue(life.epoch(), AgentRuns.Charge.FREE, now, Duration.ZERO, null));
            }
            return false;
        }

        private void become(Optional<AgentRunLife> life) {
            entry = entry().with(life.orElseThrow());
        }
    }
}
