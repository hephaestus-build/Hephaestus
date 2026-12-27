package de.tum.cit.aet.hephaestus.operations.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyShort;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.contract.MentorFigures;
import de.tum.cit.aet.hephaestus.operations.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.operations.settings.spi.ReleaseGate;
import de.tum.cit.aet.hephaestus.operations.settings.spi.UsagePeriod;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

/** Which half-years a run releases (ADR 0153 decisions 4 to 6). */
class UsageReleaseServiceTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-04-20T00:00:00Z");
    private static final ReleaseGate ON = new ReleaseGate(true, 7);
    private static final ReleaseGate OFF = new ReleaseGate(false, 7);

    @Mock
    private UsageReleaseStore releases;

    @Mock
    private Reviews reviews;

    @Mock
    private MentorFigures mentor;

    @Mock
    private PublicUsagePolicy policy;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    private UsageReleaseService service() {
        return new UsageReleaseService(
                new UsageReleaser(releases, reviews, mentor, policy), Clock.fixed(NOW, ZoneOffset.UTC), meters);
    }

    @Test
    void shouldReleaseNoPeriodBeforeItsDueTime() {
        // 2025-10 ends on 1 April 2026 and is due 14 days later, at 2026-04-15T00:00Z.
        assertThat(UsagePeriod.latestReleasable(Instant.parse("2026-04-14T23:59:59Z"))
                        .key())
                .isEqualTo("2025-04");
        assertThat(UsagePeriod.latestReleasable(Instant.parse("2026-04-15T00:00:00Z"))
                        .key())
                .isEqualTo("2025-10");
        assertThat(UsagePeriod.latestReleasable(Instant.parse("2026-10-14T23:59:59Z"))
                        .key())
                .isEqualTo("2025-10");
        assertThat(UsagePeriod.latestReleasable(Instant.parse("2026-10-15T00:00:00Z"))
                        .key())
                .isEqualTo("2026-04");
    }

    @Test
    void shouldComputeNothingWhileThePageIsOff() {
        when(policy.lockForRelease()).thenReturn(OFF);

        assertThat(service().releaseDue()).isZero();
        verifyNoInteractions(reviews, mentor);
        assertThat(meters.get("practice.usage.release.runs")
                        .tag("outcome", "success")
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    void shouldComputeNothingWhenTheLatestDuePeriodIsStored() {
        when(policy.lockForRelease()).thenReturn(ON);
        when(releases.findLatestPeriodStart()).thenReturn(Optional.of(LocalDate.of(2025, 10, 1)));

        assertThat(service().releaseDue()).isZero();
        verifyNoInteractions(reviews, mentor);
    }

    @Test
    void shouldReleaseInOrderThePeriodsThatBecameDueWhileThePageWasOff() {
        when(policy.lockForRelease()).thenReturn(OFF, ON);
        when(releases.findLatestPeriodStart()).thenReturn(Optional.of(LocalDate.of(2024, 10, 1)));
        when(policy.unchangedUntilCommit(ON)).thenReturn(true);
        when(reviews.usage(any(), any())).thenReturn(List.of());
        when(releases.insertOnce(any(), any(), any(), anyShort(), any())).thenReturn(1);

        var service = service();
        assertThat(service.releaseDue()).as("off").isZero();

        assertThat(service.releaseDue()).isEqualTo(2);
        assertThat(meters.get("practice.usage.releases").counter().count())
                .as("each released half-year is counted")
                .isEqualTo(2.0);
        var order = inOrder(releases);
        order.verify(releases).insertOnce(eq(LocalDate.of(2025, 4, 1)), any(), any(), anyShort(), any());
        order.verify(releases).insertOnce(eq(LocalDate.of(2025, 10, 1)), any(), any(), anyShort(), any());
    }

    @Test
    void shouldMakeTheFirstReleaseWhenThePageIsOnAgainAndNothingIsStored() {
        when(policy.lockForRelease()).thenReturn(OFF, ON);
        when(releases.findLatestPeriodStart()).thenReturn(Optional.empty());
        when(reviews.usage(any(), any())).thenReturn(List.of());

        var service = service();
        assertThat(service.releaseDue()).as("off").isZero();
        verifyNoInteractions(reviews, mentor);

        assertThat(service.releaseDue()).as("no practice review yet").isZero();
        verify(reviews).usage(UsageReleaser.BEGINNING.start(), LocalDate.of(2025, 10, 1));
        verify(mentor).delivered(UsageReleaser.BEGINNING.start(), LocalDate.of(2025, 10, 1));
        verify(releases, never()).insertOnce(any(), any(), any(), anyShort(), any());
    }

    @Test
    void shouldDiscardTheRunWhenTheSettingsChangedWhileItCounted() {
        when(policy.lockForRelease()).thenReturn(ON);
        when(policy.unchangedUntilCommit(ON)).thenReturn(false);
        when(releases.findLatestPeriodStart()).thenReturn(Optional.empty());
        when(reviews.usage(any(), any()))
                .thenReturn(List.of(new Reviews.Usage("2025-10", Reviews.Figure.PRACTICE_REVIEWS, 10, 100, 10)));
        when(releases.insertOnce(any(), any(), any(), anyShort(), any())).thenReturn(1);

        // The releaser throws, which rolls back what it staged; the run is not a failure.
        assertThatThrownBy(() -> new UsageReleaser(releases, reviews, mentor, policy).releaseDue(NOW))
                .isInstanceOf(ReleaseDiscarded.class);
        assertThat(service().releaseDue()).isZero();
        assertThat(meters.get("practice.usage.release.runs")
                        .tag("outcome", "success")
                        .counter()
                        .count())
                .isOne();
    }

    @Test
    void shouldCountAFailedRun() {
        when(policy.lockForRelease()).thenThrow(new IllegalStateException("database down"));

        try {
            service().releaseDue();
        } catch (IllegalStateException expected) {
            // The job rethrows, and the counter shows it.
        }
        assertThat(meters.get("practice.usage.release.runs")
                        .tag("outcome", "failure")
                        .counter()
                        .count())
                .isOne();
    }
}
