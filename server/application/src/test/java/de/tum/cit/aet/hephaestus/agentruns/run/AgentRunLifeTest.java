package de.tum.cit.aet.hephaestus.agentruns.run;

import static de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.minutes;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.Change;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases.LifeCase;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunLife.Time;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** Which change of a run is allowed, and what it does. {@link AgentRunsIntegrationTest} runs the same cases in SQL. */
class AgentRunLifeTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");

    @ParameterizedTest
    @MethodSource({
        "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases#life",
        "de.tum.cit.aet.hephaestus.agentruns.run.AgentRunCases#lifeOfAComposition"
    })
    void shouldChangeARunAsItsLineSays(LifeCase line) {
        AgentRunLife before = line.run().at(NOW);

        assertThat(difference(before, apply(line.change(), before, Time.of(NOW))))
                .isEqualTo(line.after());
    }

    @Test
    void shouldAllowEachChangeForSomeRunsAndMakeOnlyTransitionsThatTheStateTableAllows() {
        for (Change change : AgentRunCases.changes()) {
            int allowed = 0;
            int refused = 0;
            for (var run : AgentRunCases.everyRun()) {
                AgentRunLife before = run.at(NOW);
                Optional<AgentRunLife> after = apply(change, before, Time.of(NOW));
                if (after.isEmpty()) {
                    refused++;
                    continue;
                }
                allowed++;
                assertThat(before.state().canTransitionTo(after.get().state()))
                        .as("%s on %s", change, before)
                        .isTrue();
            }
            if (change.stale()) assertThat(allowed).as(change.name()).isZero();
            else assertThat(allowed).as(change.name()).isPositive();
            assertThat(refused).as(change.name()).isPositive();
        }
    }

    @Test
    void shouldReadTheDeadlineOfAConversationOnItsOwnClock() {
        var turn = AgentRunCases.leased(AgentRunKind.TURN).deadline(minutes(20)).at(NOW);
        var review =
                AgentRunCases.leased(AgentRunKind.REVIEW).deadline(minutes(20)).at(NOW);
        var replay = new Time(NOW, NOW.plus(minutes(20)));

        assertThat(turn.renew(1, Time.of(NOW), AgentRunCases.LEASES)).isPresent();
        assertThat(turn.renew(1, replay, AgentRunCases.LEASES)).isEmpty();
        assertThat(review.renew(1, replay, AgentRunCases.LEASES)).isPresent();
    }

    @Test
    void shouldNotEndARunThatWaitsBehindItsSubjectForWaitingTooLong() {
        var waited = AgentRunCases.queued(AgentRunKind.TURN).within(minutes(1)).at(NOW);

        assertThat(waited.endLate(0, AgentRunStopReason.NOT_STARTED, Time.of(NOW), false))
                .isEmpty();
        assertThat(waited.endLate(0, AgentRunStopReason.NOT_STARTED, Time.of(NOW), true))
                .isPresent();
    }

    @Test
    void shouldNotTakeALeaseThatEndsNowAsLost() {
        var leased = AgentRunCases.leased(AgentRunKind.REVIEW).lease(minutes(0)).at(NOW);
        Time time = Time.of(NOW);

        assertThat(leased.takeBack(1, time, minutes(1))).isEmpty();
        assertThat(leased.replace(1, time)).isEmpty();
        assertThat(leased.endLate(1, AgentRunStopReason.ATTEMPTS_EXHAUSTED, time, true))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(AgentRunStopReason.class)
    void shouldLeaveTheFindingsOfTheReaperToTheReaper(AgentRunStopReason reason) {
        var leased = AgentRunCases.leased(AgentRunKind.REVIEW).at(NOW);
        boolean finding = List.of(AgentRunStopReason.ATTEMPTS_EXHAUSTED, AgentRunStopReason.NOT_STARTED)
                .contains(reason);

        assertThat(leased.end(1, reason).isPresent()).isEqualTo(!finding);
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "retry",
            value = {
                "false, 0, 2, retry",
                "false, 1, 2, retry",
                "false, 2, 2, ATTEMPTS_EXHAUSTED",
                "false, 0, 0, ATTEMPTS_EXHAUSTED",
                "true,  0, 2, DEADLINE",
                "true,  2, 2, DEADLINE",
            })
    void shouldEndALostRunAtItsDeadlineOrAfterItsLastRetry(
            boolean pastDeadline, int attempt, int retries, @Nullable AgentRunStopReason reason) {
        assertThat(AgentRunLife.lostClaimEnds(pastDeadline, attempt, retries)).isEqualTo(reason);
    }

    @Test
    void shouldNameWhyAWaitEnds() {
        assertThat(AgentRunLife.waitEnds(true)).isEqualTo(AgentRunStopReason.DEADLINE);
        assertThat(AgentRunLife.waitEnds(false)).isEqualTo(AgentRunStopReason.NOT_STARTED);
    }

    private static Optional<AgentRunLife> apply(Change change, AgentRunLife before, Time time) {
        var ref = new AgentRunRef(new UUID(0, 1), 1);
        return change.rule().apply(change.target(ref, "subject", before, NOW), time);
    }

    /** The values that a change set, in the order of the record. */
    private static String difference(AgentRunLife before, Optional<AgentRunLife> after) {
        if (after.isEmpty()) return "refused";
        List<String> changed = new ArrayList<>();
        var was = AgentRunCases.values(before);
        AgentRunCases.values(after.get()).forEach((name, value) -> {
            if (!Objects.equals(was.get(name), value)) changed.add(name + "=" + text(value));
        });
        return changed.isEmpty() ? "unchanged" : String.join(" ", changed);
    }

    private static String text(@Nullable Object value) {
        if (value instanceof Instant at) return AgentRunCases.offset(Duration.between(NOW, at));
        return value == null ? "none" : value.toString();
    }
}
