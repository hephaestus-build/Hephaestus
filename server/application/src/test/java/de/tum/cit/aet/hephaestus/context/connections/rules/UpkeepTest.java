package de.tum.cit.aet.hephaestus.context.connections.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Expiry;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Failure;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Question;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.StoredToken;
import de.tum.cit.aet.hephaestus.context.connections.rules.Upkeep.Waiting;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

@Tag("unit")
class UpkeepTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 12);
    private static final Instant NOW = Instant.parse("2026-12-12T00:00:00Z");
    private static final Question ASKED = new Question(3, Set.of(1L, 2L));

    @ParameterizedTest(name = "readable={0} refused={1} known={2} renewing={3} seen={4}: {5}")
    @CsvSource({
        // Nobody looked at this token on this server.
        "true, false, false, false, , true",
        "true, false, false, false, 2, true",
        // This server looked and got no answer, or the end is stored.
        "true, false, false, false, 3, false",
        "true, false, true, false, 2, false",
        // Only a look finds a refused token accepted again.
        "true, true, true, false, 3, true",
        // Only a look tells if a renewal without a stored result took effect.
        "true, false, true, true, 3, true",
        "false, true, true, true, 3, false",
        "false, false, false, false, , false"
    })
    void shouldLookAtATokenThatIsRefusedOrNewOrBetweenTwoTokens(
            boolean readable, boolean refused, boolean known, boolean renewing, @Nullable Long seen, boolean due) {
        assertThat(new StoredToken(readable, refused, known, renewing, 3).lookDue(seen))
                .isEqualTo(due);
    }

    @ParameterizedTest(name = "sent {0} seconds ago: {1}")
    @CsvSource({", false", "0, true", "119, true", "120, false", "86400, false"})
    void shouldLeaveATokenAloneWhileItsRenewalCanRun(@Nullable Long secondsAgo, boolean runs) {
        Instant sentAt = secondsAgo == null ? null : NOW.minusSeconds(secondsAgo);

        assertThat(Upkeep.renewalRuns(sentAt, Duration.ofMinutes(2), NOW)).isEqualTo(runs);
    }

    @ParameterizedTest(name = "ends {0}, renewed {1} days before: expiring={2} renew={3}")
    @CsvSource({
        ", 7, false, false",
        "2026-12-20, 7, false, false",
        "2026-12-19, 7, true, true",
        "2026-12-11, 7, true, true",
        // The tool renews no token.
        "2026-12-13, 0, false, false",
        "2026-12-12, 0, true, false",
        "2026-12-12, -1, true, false"
    })
    void shouldRenewATokenOnlyInTheDaysBeforeItEnds(
            @Nullable LocalDate end, int daysBefore, boolean expiring, boolean renew) {
        assertThat(Expiry.of(end, TODAY, daysBefore)).isEqualTo(new Expiry(expiring, renew));
    }

    @ParameterizedTest(name = "refused={0} expiring={1} renewing={2}: lost={3} expiring={4}")
    @CsvSource({
        "true, true, false, false, false",
        "true, false, false, false, false",
        "false, true, false, false, true",
        "false, false, false, false, false",
        // The renewal ended the token that the provider refuses now. Without an answer, that stays open.
        "true, true, true, true, false",
        "false, true, true, false, true"
    })
    void shouldReportOnlyTheRefusalOfATokenThatAlsoEnds(
            boolean refused, boolean expiring, boolean renewing, boolean lost, boolean reportsExpiring) {
        assertThat(Failure.ofLook(refused, expiring, renewing))
                .isEqualTo(new Failure(lost, refused, reportsExpiring, lost));
    }

    @Test
    void shouldRecordARenewalAsUncertainUnlessALimitStoppedIt() {
        assertThat(Failure.ofRenewal(true)).isEqualTo(new Failure(true, true, false, true));
        assertThat(Failure.ofRenewal(false)).isEqualTo(new Failure(true, false, true, false));
        assertThat(Failure.ofLimitedRenewal()).isEqualTo(new Failure(false, false, true, true));
    }

    @ParameterizedTest(name = "problem={0} complete={1}: {2}")
    @CsvSource({"false, true, false", "true, true, true", "false, false, true"})
    void shouldCheckWebhooksThatAreMissingOrHaveAProblemWhenNoCheckWaits(
            boolean problemOpen, boolean complete, boolean due) {
        assertThat(ASKED.due(null, NOW, problemOpen, complete)).isEqualTo(due);
    }

    static Stream<Arguments> waits() {
        return Stream.of(
                arguments("before the wait ends", ASKED, NOW.minusNanos(1), false),
                arguments("when the wait ends", ASKED, NOW, true),
                arguments("another credential", new Question(4, ASKED.projects()), NOW.minusNanos(1), true),
                arguments("another project", new Question(3, Set.of(1L, 3L)), NOW.minusNanos(1), true));
    }

    @ParameterizedTest(name = "{0}: {3}")
    @MethodSource("waits")
    void shouldWaitAfterACheckUnlessThereIsSomethingNewToAsk(String name, Question now, Instant at, boolean due) {
        assertThat(now.due(new Waiting(ASKED, 1, NOW), at, true, false)).isEqualTo(due);
    }

    @ParameterizedTest(name = "after {0} tries: {1} minutes")
    @CsvSource({"0, 5", "1, 10", "2, 20", "3, 40", "4, 60", "5, 60", "64, 60"})
    void shouldDoubleTheWaitUpToOneHour(int tries, long minutes) {
        var last = tries == 0 ? null : new Waiting(ASKED, tries, NOW);
        assertThat(ASKED.postpone(last, NOW, true))
                .isEqualTo(new Waiting(ASKED, tries + 1, NOW.plus(Duration.ofMinutes(minutes))));
    }

    @Test
    void shouldStartWithTheFirstWaitForAnotherQuestionOrARefusedCredential() {
        var last = new Waiting(ASKED, 4, NOW);
        var first = NOW.plus(Duration.ofMinutes(5));
        var renewed = new Question(4, ASKED.projects());
        var moved = new Question(3, Set.of(1L));

        assertThat(renewed.postpone(last, NOW, true)).isEqualTo(new Waiting(renewed, 1, first));
        assertThat(moved.postpone(last, NOW, true)).isEqualTo(new Waiting(moved, 1, first));
        assertThat(ASKED.postpone(last, NOW, false)).isEqualTo(new Waiting(ASKED, 1, first));
    }

    static Stream<Arguments> stored() {
        return Stream.of(
                arguments("nothing stored", true, false, Set.of(), Set.of(1L), false),
                arguments("nothing stored, no project", true, false, Set.of(), Set.of(), false),
                arguments("the account", true, true, Set.of(), Set.of(1L), true),
                arguments("the account, old address", false, true, Set.of(), Set.of(1L), false),
                arguments("each project", true, false, Set.of(1L, 2L), Set.of(1L, 2L), true),
                arguments("each project, old address", false, false, Set.of(1L, 2L), Set.of(1L, 2L), false),
                arguments("a project is missing", true, false, Set.of(1L), Set.of(1L, 2L), false),
                arguments("a project too many", true, false, Set.of(1L, 2L), Set.of(1L), false));
    }

    @ParameterizedTest(name = "{0}: {5}")
    @MethodSource("stored")
    void shouldBeCompleteWithExactlyTheNeededWebhooks(
            String name, boolean current, boolean account, Set<Long> projects, Set<Long> monitored, boolean complete) {
        assertThat(Upkeep.complete(current, account, projects, monitored)).isEqualTo(complete);
    }
}
