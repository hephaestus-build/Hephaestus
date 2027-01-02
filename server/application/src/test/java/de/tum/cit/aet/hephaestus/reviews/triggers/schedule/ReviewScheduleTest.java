package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewCadence;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class ReviewScheduleTest extends BaseUnitTest {
    @Test
    void dailyAndWeeklyCadenceKeepTheirDeclaredIntervals() {
        assertThat(ReviewCadence.DAILY.interval()).isEqualTo(Duration.ofDays(1));
        assertThat(ReviewCadence.WEEKLY.interval()).isEqualTo(Duration.ofDays(7));
        assertThat(ReviewCadence.DAILY.maxLookback()).isEqualTo(2);
        assertThat(ReviewCadence.WEEKLY.maxLookback()).isEqualTo(7);
    }

    @Test
    void enabledHasAReverseState() {
        var s = ReviewSchedule.builder().kind("github.pull_request").build();
        assertThat(s.isEnabled()).isTrue();
        s.setEnabled(false);
        assertThat(s.isEnabled()).isFalse();
        s.setEnabled(true);
        assertThat(s.isEnabled()).isTrue();
    }
}
