package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorMetrics;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorReviewCounts;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The waiting gauge: no value before the first read, 0 when nothing waits, else the age; a failed read keeps it. */
@Tag("unit")
class MentorReviewWaitingTest {
    private final MentorReviewWaitingRepository rows = mock(MentorReviewWaitingRepository.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MentorReviewWaiting waiting = new MentorReviewWaiting(rows, new MentorReviewCounts(registry));

    @Test
    void shouldReportNoValueBeforeTheFirstRead() {
        assertThat(waited("event")).isNaN();
        assertThat(waited("attempt")).isNaN();
    }

    @Test
    void shouldReportTheAgeOfEachStage() {
        when(rows.oldestWaiting()).thenReturn(List.of(age("event", 2700.5), age("attempt", 3000.0)));

        waiting.sample();

        assertThat(waited("event")).isEqualTo(2700.5);
        assertThat(waited("attempt")).isEqualTo(3000.0);
    }

    @Test
    void shouldReportZeroWhenNothingWaits() {
        when(rows.oldestWaiting()).thenReturn(List.of(age("event", 0), age("attempt", 0)));

        waiting.sample();

        assertThat(waited("event")).isZero();
        assertThat(waited("attempt")).isZero();
    }

    @Test
    void shouldNeverReportANegativeAge() {
        when(rows.oldestWaiting()).thenReturn(List.of(age("event", -3.0), age("attempt", 1.0)));

        waiting.sample();

        assertThat(waited("event")).isZero();
        assertThat(waited("attempt")).isEqualTo(1.0);
    }

    @Test
    void shouldReportNoValueForAStageThatTheReadDoesNotName() {
        when(rows.oldestWaiting()).thenReturn(List.of(age("event", 12.0)));

        waiting.sample();

        assertThat(waited("event")).isEqualTo(12.0);
        assertThat(waited("attempt")).isNaN();
    }

    @Test
    void shouldKeepTheLastValueAfterAFailedReadCountItAndLogOnlyItsType() {
        when(rows.oldestWaiting())
                .thenReturn(List.of(age("event", 90.0), age("attempt", 80.0)))
                .thenThrow(new IllegalStateException("connection refused for secret-host"));
        waiting.sample();
        assertThat(failedReads()).isZero();

        try (var logs = new LogCapture(MentorReviewWaiting.class)) {
            waiting.sample();

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .contains("Mentor review waiting read failed")
                    .doesNotContain("secret-host");
            assertThat(logs.events("mentoring.review.waiting.read.failed"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("error.type", "java.lang.IllegalStateException")
                            .hasSize(2));
        }

        assertThat(waited("event")).as("a stall alert keeps firing").isEqualTo(90.0);
        assertThat(waited("attempt")).isEqualTo(80.0);
        assertThat(failedReads()).isEqualTo(1);
    }

    @Test
    void shouldKeepBothAgesWhenReadingTheSecondStageFails() {
        var broken = mock(MentorReviewWaitingRepository.Waiting.class);
        when(broken.getStage()).thenReturn("attempt");
        when(broken.getSeconds()).thenThrow(new IllegalStateException("read failed"));
        when(rows.oldestWaiting())
                .thenReturn(List.of(age("event", 90.0), age("attempt", 80.0)))
                .thenReturn(List.of(age("event", 0.0), broken));

        waiting.sample();
        waiting.sample();

        assertThat(waited("event")).isEqualTo(90.0);
        assertThat(waited("attempt")).isEqualTo(80.0);
        assertThat(failedReads()).isEqualTo(1);
    }

    @Test
    void shouldReportNoValueWhenTheFirstReadFailsAndTheNextOneRecovers() {
        when(rows.oldestWaiting())
                .thenThrow(new IllegalStateException("down"))
                .thenReturn(List.of(age("event", 5.0), age("attempt", 6.0)));

        waiting.sample();

        assertThat(waited("event")).isNaN();
        assertThat(failedReads()).isEqualTo(1);

        waiting.sample();

        assertThat(waited("event")).isEqualTo(5.0);
        assertThat(waited("attempt")).isEqualTo(6.0);
        assertThat(failedReads()).as("a good read counts no failure").isEqualTo(1);
    }

    @Test
    void shouldRegisterTheFailureCounterAtStartSoThatItIsZeroNotAbsent() {
        assertThat(failedReads()).isZero();
    }

    private double failedReads() {
        return registry.get(MentorMetrics.REVIEW_WAITING_READ_FAILED).counter().count();
    }

    private double waited(String stage) {
        return registry.get(MentorMetrics.REVIEW_WAITING)
                .tag("stage", stage)
                .gauge()
                .value();
    }

    private static MentorReviewWaitingRepository.Waiting age(String stage, double seconds) {
        return new MentorReviewWaitingRepository.Waiting() {
            @Override
            public String getStage() {
                return stage;
            }

            @Override
            public double getSeconds() {
                return seconds;
            }
        };
    }
}
