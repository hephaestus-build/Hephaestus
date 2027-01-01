package de.tum.cit.aet.hephaestus.context.connections.contract;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RateLimitSnapshotTest extends BaseUnitTest {
    private static final Instant RESET = Instant.parse("2026-01-01T12:00:00Z");
    private static final Instant OBSERVED = RESET.minusSeconds(600);
    private static final Instant THROTTLED = RESET.minusSeconds(60);

    @ParameterizedTest
    @CsvSource({"2026-01-01T11:59:59Z, true", "2026-01-01T12:00:00Z, false", "2026-01-01T12:00:01Z, false"})
    void shouldShowTheCountOnlyUntilItsWindowEnds(Instant now, boolean open) {
        assertThat(RateLimitSnapshot.observed(5000, 7, RESET, OBSERVED, THROTTLED, now))
                .isEqualTo(new RateLimitSnapshot(5000, open ? 7 : null, open ? RESET : null, OBSERVED, THROTTLED));
    }
}
