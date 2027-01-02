package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters.Outcome;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.metrics.FeedbackMetrics;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.platform.egress.EmergencyStop;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Tag("unit")
class QuestionMetersTest {
    private static final Instant ASKED = Instant.parse("2026-04-04T12:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final SessionDeliveries deliveries = mock(SessionDeliveries.class);
    private final Clock clock = Clock.fixed(ASKED.plusSeconds(90), ZoneOffset.UTC);
    private final QuestionMeters meters = new QuestionMeters(registry, deliveries, clock);

    @AfterEach
    void clear() {
        TransactionSynchronizationManager.clear();
    }

    private double ended(String outcome, String reason) {
        return registry.get(FeedbackMetrics.QUESTION_ENDED)
                .tags("outcome", outcome, "reason", reason)
                .counter()
                .count();
    }

    @Test
    void shouldCountNothingBeforeTheCommit() {
        var question = UUID.randomUUID();
        when(deliveries.askedAt(11, 42, question)).thenReturn(Optional.of(ASKED));
        TransactionSynchronizationManager.initSynchronization();
        meters.ended(Outcome.ANSWERED, null);
        meters.sent(11, 42, "reply:" + question);
        var timer = registry.get(FeedbackMetrics.QUESTION_FIRST_ANSWER).timer();
        assertThat(ended("answered", "none")).isZero();
        assertThat(timer.count()).isZero();

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        assertThat(ended("answered", "none")).isOne();
        assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(90);
    }

    /** A point of a review has its own key, and a corrected answer has no time of arrival. */
    @Test
    void shouldTimeOnlyTheFirstAnswerToAQuestion() {
        meters.sent(11, 42, "point-1");
        meters.sent(11, 42, "reply:" + UUID.randomUUID());
        assertThat(registry.get(FeedbackMetrics.QUESTION_FIRST_ANSWER).timer().count())
                .isZero();
    }

    @ParameterizedTest
    @CsvSource(
            value = {"notAllowed, not_allowed", "stale, stale", "Maya asked about item 7, other", "NULL, other"},
            nullValues = "NULL")
    void shouldLabelARefusalWithOneOfTheKnownReasons(@Nullable String reason, String label) {
        meters.ended(Outcome.REFUSED, reason);
        meters.ended(Outcome.FAILED, reason);
        assertThat(ended("refused", label)).isOne();
        assertThat(ended("failed", "none")).isOne();
    }

    /** An emergency stop holds every answer on purpose, so it is no late question. */
    @ParameterizedTest
    @CsvSource({"false, 90", "true, 0"})
    void shouldShowHowLongTheOldestQuestionWaits(boolean stopped, double seconds) {
        var stop = mock(EmergencyStop.class);
        when(stop.isOn()).thenReturn(stopped);
        when(deliveries.oldestQuestion()).thenReturn(Optional.of(ASKED));
        var gauges = new StoredGauges(registry, clock, GaugeFixtures.organizations());
        new QuestionAge(deliveries, stop, gauges, clock).register();

        gauges.sample();

        assertThat(registry.get(FeedbackMetrics.QUESTION_OLDEST_OPEN).gauge().value())
                .isEqualTo(seconds);
    }
}
