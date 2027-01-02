package de.tum.cit.aet.hephaestus.reviews.runs.checks.trend;

import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.judged;
import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.noVerdict;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Tag("unit")
class OpportunityBundlerTest {

    @Test
    void shouldTreatBurstySameDayArtifactsAsSeparateOpportunities() {
        OpportunityBundler.Bundles check = bundle(
                judged(1, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET),
                judged(2, UUID.randomUUID(), "2026-08-11T09:01:00Z", CheckOutcome.MET),
                judged(3, UUID.randomUUID(), "2026-08-11T09:02:00Z", CheckOutcome.NOT_MET));

        assertThat(check.current()).hasSize(3);
    }

    @Test
    void shouldNotTurnCalendarGapIntoABundleBoundary() {
        OpportunityBundler.Bundles check = bundle(
                judged(1, UUID.randomUUID(), "2026-07-01T09:00:00Z", CheckOutcome.NOT_MET),
                judged(2, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET));

        assertThat(check.current()).hasSize(2);
        assertThat(check.previous()).isEmpty();
    }

    @Test
    void shouldUseStableArtifactOrderWhenTimestampsTie() {
        CheckView first = judged(1, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET);
        CheckView second = judged(2, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.NOT_MET);

        OpportunityBundler.Bundles forward =
                OpportunityBundler.bundle(List.of(first, second), Instant.parse("2026-05-01T00:00:00Z"), 1);
        OpportunityBundler.Bundles reversed =
                OpportunityBundler.bundle(List.of(second, first), Instant.parse("2026-05-01T00:00:00Z"), 1);

        assertThat(forward.current().getFirst().itemId()).isEqualTo(2);
        assertThat(reversed.current().getFirst().itemId()).isEqualTo(2);
    }

    @Test
    void shouldDiscardOpportunitiesOutsideTheHorizon() {
        OpportunityBundler.Bundles check = OpportunityBundler.bundle(
                List.of(
                        judged(1, UUID.randomUUID(), "2026-01-01T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(2, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET)),
                Instant.parse("2026-05-01T00:00:00Z"),
                4);

        assertThat(check.trail()).hasSize(1);
    }

    @Test
    void shouldReportHowManyMoreOpportunitiesEnableComparison() {
        OpportunityBundler.Bundles check = bundle(
                judged(1, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET),
                judged(2, UUID.randomUUID(), "2026-08-11T10:00:00Z", CheckOutcome.MET),
                judged(3, UUID.randomUUID(), "2026-08-11T11:00:00Z", CheckOutcome.NOT_MET),
                judged(4, UUID.randomUUID(), "2026-08-11T12:00:00Z", CheckOutcome.NOT_MET),
                judged(5, UUID.randomUUID(), "2026-08-11T13:00:00Z", CheckOutcome.NOT_MET));

        assertThat(check.current()).hasSize(4);
        assertThat(check.previous()).hasSize(1);
        assertThat(check.opportunitiesUntilComparable(4, 3)).isEqualTo(2);
    }

    @ParameterizedTest(name = "{0} decided pieces of work leave {1} to go")
    @CsvSource({"0, 8", "2, 6", "4, 4", "6, 2", "8, 0"})
    void shouldCountWhatTheCurrentBundleLacksBeforeThePreviousOne(int decided, int missing) {
        CheckView[] practiceChecks = new CheckView[decided];
        for (int index = 0; index < decided; index++) {
            practiceChecks[index] =
                    judged(index + 1, UUID.randomUUID(), "2026-08-11T0" + index + ":00:00Z", CheckOutcome.MET);
        }

        assertThat(bundle(practiceChecks).opportunitiesUntilComparable(4, 4)).isEqualTo(missing);
    }

    @Test
    void shouldKeepAnOpportunityThatProducedNoVerdictOutOfTheBundles() {
        // It stays in the trail: the practice looked at this piece of reviewed work, which is a different fact from
        // never
        // having reviewed it. But it carries no verdict, so it must not become a sample.
        OpportunityBundler.Bundles check = bundle(
                judged(1, UUID.randomUUID(), "2026-08-11T09:00:00Z", CheckOutcome.MET),
                noVerdict(2, UUID.randomUUID(), "2026-08-11T10:00:00Z"),
                judged(3, UUID.randomUUID(), "2026-08-11T11:00:00Z", CheckOutcome.NOT_MET));

        assertThat(check.trail()).hasSize(3);
        assertThat(check.current()).hasSize(2);
        assertThat(check.current())
                .noneMatch(opportunity -> opportunity.outcomes().doesNotApply() > 0);
    }

    private static OpportunityBundler.Bundles bundle(CheckView... practiceChecks) {
        return OpportunityBundler.bundle(List.of(practiceChecks), Instant.parse("2026-05-01T00:00:00Z"), 4);
    }
}
