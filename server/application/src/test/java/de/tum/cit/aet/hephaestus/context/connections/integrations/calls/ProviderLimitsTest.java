package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ProviderLimitsTest extends BaseUnitTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    private final ProviderLimits limits = new ProviderLimits(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void shouldHoldOnlyTheCallsUnderTheLimitThatMustWait() {
        limits.observed("server export", wait(NOW.plusSeconds(30)));

        assertThatThrownBy(() -> limits.check("server export"))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(NOW.plusSeconds(30)));
        assertThatCode(() -> limits.check("server list")).doesNotThrowAnyException();
    }

    @Test
    void shouldLetCallsPassWhenTheWaitIsOver() {
        limits.observed("a", wait(NOW));

        assertThatCode(() -> limits.check("a")).doesNotThrowAnyException();
    }

    @Test
    void shouldKeepTheLatestWaitWhenAnswersArriveOutOfOrder() {
        limits.observed("a", wait(NOW.plusSeconds(60)));
        limits.observed("a", wait(NOW.plusSeconds(10)));
        limits.observed("a", count(4, NOW.plusSeconds(60)));

        assertThatThrownBy(() -> limits.check("a"))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(NOW.plusSeconds(60)));
    }

    @Test
    void shouldKeepTheLowestCountOfTheCurrentWindow() {
        Instant reset = NOW.plusSeconds(600);
        limits.observed("a", count(40, reset));
        limits.observed("a", count(38, reset));
        limits.observed("a", count(39, reset));
        limits.observed("a", count(2, reset.minusSeconds(3600)));
        assertThat(remaining()).isEqualTo(38);

        limits.observed("a", count(5000, reset.plusSeconds(3600)));
        assertThat(remaining()).isEqualTo(5000);
    }

    @Test
    void shouldTakeNoCountFromAnEarlierWindow() {
        Instant reset = NOW.plusSeconds(600);
        limits.observed("a", new RateLimitSnapshot(5000, null, reset, NOW, null));

        limits.observed("a", count(0, reset.minusSeconds(300)));
        assertThat(remaining()).isNull();

        limits.observed("a", count(4000, reset));
        assertThat(remaining()).isEqualTo(4000);
    }

    @Test
    void shouldNotHoldCallsForLongerThanADayAfterAWrongHeader() {
        limits.observed("a", wait(Instant.MAX));

        assertThatThrownBy(() -> limits.check("a"))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(NOW.plus(Duration.ofDays(1))));
    }

    @Test
    void shouldIgnoreAWrongResetAndKeepTheCount() {
        Instant reset = NOW.plusSeconds(3600);
        limits.observed("a", count(7, Instant.MAX));
        assertThat(remaining()).isEqualTo(7);

        limits.observed("a", count(4999, reset));
        assertThat(remaining()).isEqualTo(4999);

        limits.observed("a", count(4998, NOW.plus(Duration.ofDays(2))));
        limits.observed("a", count(4990, reset));
        assertThat(limits.latest("a"::equals)).get().satisfies(last -> {
            assertThat(last.remaining()).isEqualTo(4990);
            assertThat(last.resetAt()).isEqualTo(reset);
        });
    }

    /** A wrong clock names a wrong reset in every answer. The count must rise again in the next window. */
    @Test
    void shouldTakeTheNewestCountWhileNoAnswerNamesAUsableReset() {
        Instant wrong = NOW.plus(Duration.ofDays(2));
        limits.observed("a", count(7, wrong));
        limits.observed("a", new RateLimitSnapshot(5000, 4999, wrong, NOW.plusSeconds(60), null));
        assertThat(remaining()).isEqualTo(4999);

        limits.observed("a", new RateLimitSnapshot(5000, 3, wrong, NOW.plusSeconds(30), null));
        limits.observed("a", new RateLimitSnapshot(null, null, null, NOW.plusSeconds(90), NOW.plusSeconds(95)));
        assertThat(remaining())
                .as("neither an older answer nor one without a count")
                .isEqualTo(4999);
    }

    @Test
    void shouldShowTheLongestWaitBeforeANewerShortOne() {
        limits.observed("server export", wait(NOW.plusSeconds(600)));
        limits.observed(
                "server list", new RateLimitSnapshot(null, null, null, NOW.plusSeconds(1), NOW.plusSeconds(10)));

        assertThat(limits.latest(name -> name.startsWith("server")))
                .get()
                .extracting(RateLimitSnapshot::throttledUntil)
                .isEqualTo(NOW.plusSeconds(600));
    }

    @Test
    void shouldForgetANameThatNoAnswerMentionedForMoreThanADay() {
        limits.observed("old", new RateLimitSnapshot(25, null, null, NOW.minus(Duration.ofDays(2)), null));

        limits.observed("new", count(1, NOW.plusSeconds(60)));

        assertThat(limits.latest("old"::equals)).isEmpty();
    }

    @Test
    void shouldWaitTwiceAsLongAfterEachRefusalThatNamesNoTime() {
        var clock = MutableClock.atFixedInstant();
        var limits = new ProviderLimits(clock);
        var waits = new ArrayList<Long>();
        for (int refusal = 0; refusal < 6; refusal++) {
            Instant askedAt = clock.instant();
            clock.advance(Duration.ofSeconds(1));
            Instant until = limits.refusedWithoutTime("a", askedAt);
            waits.add(Duration.between(clock.instant(), until).toMinutes());
            assertThatThrownBy(() -> limits.check("a")).isInstanceOf(ProviderReply.ThrottleException.class);
            clock.advance(Duration.between(clock.instant(), until));
            assertThatCode(() -> limits.check("a")).doesNotThrowAnyException();
        }

        assertThat(waits).containsExactly(1L, 2L, 4L, 8L, 15L, 15L);
    }

    @Test
    void shouldCountCallsThatWereUnderWayTogetherAsOneRefusal() {
        var clock = MutableClock.atFixedInstant();
        var limits = new ProviderLimits(clock);
        Instant askedAt = clock.instant();
        clock.advance(Duration.ofSeconds(1));
        Instant first = limits.refusedWithoutTime("a", askedAt);
        clock.advance(Duration.ofSeconds(1));

        assertThat(limits.refusedWithoutTime("a", askedAt)).isEqualTo(first);
    }

    @Test
    void shouldStartAgainAtOneMinuteOnlyAfterAnAnswerToALaterCall() {
        var clock = MutableClock.atFixedInstant();
        var limits = new ProviderLimits(clock);
        Instant early = clock.instant();
        clock.advance(Duration.ofSeconds(1));
        limits.refusedWithoutTime("a", early);

        limits.accepted("a", early);
        clock.advance(Duration.ofMinutes(1));
        Instant second = clock.instant();
        clock.advance(Duration.ofSeconds(1));
        assertThat(limits.refusedWithoutTime("a", second))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(2)));

        clock.advance(Duration.ofMinutes(2));
        limits.accepted("a", clock.instant());
        Instant third = clock.instant();
        clock.advance(Duration.ofSeconds(1));
        assertThat(limits.refusedWithoutTime("a", third))
                .isEqualTo(clock.instant().plus(Duration.ofMinutes(1)));
    }

    private @Nullable Integer remaining() {
        return limits.latest("a"::equals).orElseThrow().remaining();
    }

    private static RateLimitSnapshot wait(Instant until) {
        return new RateLimitSnapshot(null, null, null, NOW, until);
    }

    private static RateLimitSnapshot count(int remaining, Instant reset) {
        return new RateLimitSnapshot(5000, remaining, reset, NOW, null);
    }
}
