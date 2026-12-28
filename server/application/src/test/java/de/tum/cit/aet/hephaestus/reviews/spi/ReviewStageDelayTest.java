package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ReviewStageDelayTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");

    @Test
    void aDelayNeedsBothTwiceTheUsualTimeAndTenExtraMinutes() {
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(240), 180.0)).isFalse();
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(780), 180.0)).isTrue();
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(780).plusNanos(1), 180.0))
                .isFalse();
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(1801), 900.5)).isTrue();
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(1801).plusNanos(1), 900.5))
                .isFalse();
        assertThat(ReviewStageDelay.delayed(NOW, NOW.minusSeconds(3600), null)).isFalse();
        assertThat(ReviewStageDelay.delayed(NOW, null, 180.0)).isFalse();
    }
}
