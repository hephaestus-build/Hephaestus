package de.tum.cit.aet.hephaestus.connections.provider.calls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
    void shouldNotHoldCallsForLongerThanADayAfterAWrongHeader() {
        limits.observed("a", wait(Instant.MAX));

        assertThatThrownBy(() -> limits.check("a"))
                .isInstanceOfSatisfying(
                        ProviderReply.ThrottleException.class,
                        limited -> assertThat(limited.until()).isEqualTo(NOW.plus(Duration.ofDays(1))));
    }

    @Test
    void shouldCountAgainAfterAnAnswerWithAWrongReset() {
        limits.observed("a", count(7, Instant.MAX));

        limits.observed("a", new RateLimitSnapshot(5000, 4999, NOW.plus(Duration.ofDays(2)), NOW.plusSeconds(1), null));

        assertThat(limits.latest("a"::equals)).get().satisfies(last -> {
            assertThat(last.remaining()).isEqualTo(4999);
            assertThat(last.resetAt()).isEqualTo(NOW.plusSeconds(1).plus(Duration.ofDays(1)));
        });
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
