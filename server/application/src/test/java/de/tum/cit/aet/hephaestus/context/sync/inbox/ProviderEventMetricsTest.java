package de.tum.cit.aet.hephaestus.context.sync.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.contract.Unanswered;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ProviderEventMetricsTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-11-10T12:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ProviderEventMetrics metrics =
            new ProviderEventMetrics(registry, Clock.fixed(NOW, ZoneOffset.UTC), EventTraceContexts.subjects());

    private static ProviderEvent stored(Duration waited) {
        return new ProviderEvent("github.acme.repo.issues", ProviderEvents.details(), new byte[0], NOW.minus(waited));
    }

    @Test
    void shouldCountTheFirstFailedClaimAfterStartup() {
        var failures = registry.get(InboxMetricNames.CLAIM_FAILURES).counter();
        assertThat(failures.count()).isZero();
        metrics.claimFailed();
        assertThat(failures.count()).isOne();
    }

    @Test
    void shouldRecordHowLongAFirstAttemptWaitedInTheInbox() {
        metrics.received(stored(Duration.ofMinutes(7)), 1);

        var lag =
                registry.get(InboxMetricNames.EVENT_LAG).tags("kind", "github").timer();
        assertThat(lag.count()).isEqualTo(1);
        assertThat(lag.totalTime(TimeUnit.MINUTES)).isEqualTo(7);
    }

    @Test
    void shouldLeaveARetryOutOfTheWait() {
        metrics.received(stored(Duration.ofMinutes(7)), 2);

        assertThat(registry.find(InboxMetricNames.EVENT_LAG).timer()).isNull();
    }

    @Test
    void shouldCountAMessageWithoutAnAnswerByItsReason() {
        metrics.unanswered(stored(Duration.ZERO).subject(), Unanswered.TOO_LATE);

        assertThat(registry.get(InboxMetricNames.EVENT_UNANSWERED)
                        .tags("kind", "github", "reason", "too_late")
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    void shouldLabelAnUnknownSubjectWithoutFailing() {
        metrics.handled(
                new ProviderEvent("unknown", ProviderEvents.details(), new byte[0], NOW),
                ProviderEventMetrics.Outcome.COMPLETED,
                1);

        assertThat(registry.get(InboxMetricNames.EVENT_PROCESS_DURATION)
                        .tags("kind", "unknown", "outcome", "completed")
                        .timer()
                        .count())
                .isEqualTo(1);
    }
}
