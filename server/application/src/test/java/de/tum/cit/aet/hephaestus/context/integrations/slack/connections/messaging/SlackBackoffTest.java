package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

/** When the throttle budget of one Slack call waits for a 429 and admits another try, and when it refuses. */
class SlackBackoffTest extends BaseUnitTest {

    private final VirtualSlackTime time = new VirtualSlackTime();

    @Test
    void shouldAdmitAnotherTryAfterTheWholeWaitWhenItAndTheNextCallFitTheBudget() {
        // A limit whose wait is over waits 1000 ms plus a jitter below 250 ms.
        SlackBackoff budget = new SlackBackoff(time, 2_000, 10_000, 50);

        assertThat(budget.awaitRetry(time.now())).isTrue();

        assertThat(time.waits())
                .singleElement()
                .satisfies(wait -> assertThat(wait).isBetween(1_000L, 1_249L));
    }

    @Test
    void shouldRefuseAtOnceWhenTheWaitAndTheNextCallDoNotFitTheBudget() {
        SlackBackoff budget = new SlackBackoff(time, 2_000, 1_100, 200);

        assertThat(budget.awaitRetry(time.now())).isFalse();

        assertThat(time.waits()).isEmpty();
    }

    @Test
    void shouldRefuseAtOnceWhenSlackAsksForAWaitBeyondTheCap() {
        // Slack asks for 120 s: within the history budget, beyond its cap. The cap refuses the wait rather than
        // shortening it.
        assertThat(SlackBackoff.history(time).awaitRetry(time.now().plusSeconds(120)))
                .isFalse();

        assertThat(time.waits()).isEmpty();
    }

    /** Another call learned the limit a while ago, so only the rest of its wait counts. */
    @Test
    void shouldWaitOnlyForTheRestOfALimitAndNeverEndBeforeIt() {
        var until = time.now().plusSeconds(15);
        time.advance(9_000);

        assertThat(SlackBackoff.interactive(time).awaitRetry(until)).isTrue();

        assertThat(time.waits())
                .singleElement()
                .satisfies(wait -> assertThat(wait).isBetween(6_000L, 6_249L));
        assertThat(time.now()).isAfterOrEqualTo(until);
    }

    @Test
    void shouldCountTheTimeOfTheCallsInTheBudget() {
        SlackBackoff budget = new SlackBackoff(time, 2_000, 1_600, 200);
        // A slow first call: the wait and the reserve (at most 1,449 ms) fit the 1,600 ms budget only if its 500 ms
        // are not counted.
        time.advance(500);

        assertThat(budget.awaitRetry(time.now())).isFalse();

        assertThat(time.waits()).isEmpty();
    }

    @Test
    void shouldRefuseAnotherTryWhenTheThreadIsInterruptedWhileItWaits() {
        SlackBackoff budget = new SlackBackoff(time, 2_000, 10_000, 50);
        try {
            Thread.currentThread().interrupt();

            assertThat(budget.awaitRetry(time.now())).isFalse();

            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
