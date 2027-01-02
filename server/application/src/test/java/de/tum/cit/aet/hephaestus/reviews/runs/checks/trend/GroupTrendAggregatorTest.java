package de.tum.cit.aet.hephaestus.reviews.runs.checks.trend;

import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.judged;
import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.noVerdict;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.TrendDirection;
import de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GroupTrendAggregatorTest {

    private final TrendProperties properties = new TrendProperties();

    @Test
    void shouldPreventThinEvidenceFromDominatingWellEvidencedPractice() {
        PracticeTrend wellEvidenced = trend(BetaPosterior.from(24, 21).differenceFrom(BetaPosterior.from(24, 3)));
        PracticeTrend thin = trend(BetaPosterior.from(3, 0).differenceFrom(BetaPosterior.from(3, 3)));

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("well", "thin"), List.of(wellEvidenced, thin), properties);

        assertThat(group.direction()).isNotEqualTo(TrendDirection.DECLINING);
    }

    @Test
    void shouldDateAnGroupSpanFromComparedOpportunitiesOnly() {
        PracticeTrend looked = PracticeTrendCalculator.calculatePractice(
                List.of(noVerdict(7L, "2026-03-01T09:00:00Z")), Instant.parse("2026-01-01T00:00:00Z"), properties);
        PracticeTrend judged = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(40L, "2026-05-01T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(55L, "2026-06-01T09:00:00Z", CheckOutcome.MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(looked, judged), properties);

        assertThat(group.support().firstOpportunityAt()).isEqualTo(Instant.parse("2026-05-01T09:00:00Z"));
        assertThat(group.support().calendarSpanDays()).isEqualTo(32);
    }

    @Test
    void shouldMergeOneArtifactSeveralPracticesSawIntoOnePoint() {
        // Two practices reviewing the same pull request is one piece of reviewed work to a reader. Merging them by
        // artifact
        // is what stops a group's chart from drawing the same PR once per practice — and what stops the
        // opportunity counts from inflating with the number of practices rather than the amount of work.
        PracticeTrend naming = PracticeTrendCalculator.calculatePractice(
                List.of(judged(40L, "2026-05-01T09:00:00Z", CheckOutcome.MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);
        PracticeTrend testing = PracticeTrendCalculator.calculatePractice(
                List.of(judged(40L, "2026-05-01T10:00:00Z", CheckOutcome.NOT_MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(naming, testing), properties);

        assertThat(group.opportunities()).hasSize(1);
        assertThat(group.opportunities().getFirst().outcomes().decided()).isEqualTo(2);
    }

    @Test
    void shouldCountOneArtifactOnceWhenPracticesPutItInDifferentBundles() {
        // Pull request 100 is current evidence for naming and previous evidence for testing, which saw four
        // newer pieces of work. Adding the two bundle counts would tell the reader the group rests on 16
        // pieces of reviewed work when it rests on 15.
        PracticeTrend naming = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(100L, "2026-06-10T09:00:00Z", CheckOutcome.MET),
                        judged(101L, "2026-06-09T09:00:00Z", CheckOutcome.MET),
                        judged(102L, "2026-06-08T09:00:00Z", CheckOutcome.MET),
                        judged(103L, "2026-06-07T09:00:00Z", CheckOutcome.MET),
                        judged(104L, "2026-06-06T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(105L, "2026-06-05T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(106L, "2026-06-04T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(107L, "2026-06-03T09:00:00Z", CheckOutcome.NOT_MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);
        PracticeTrend testing = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(200L, "2026-06-14T09:00:00Z", CheckOutcome.MET),
                        judged(201L, "2026-06-13T09:00:00Z", CheckOutcome.MET),
                        judged(202L, "2026-06-12T09:00:00Z", CheckOutcome.MET),
                        judged(203L, "2026-06-11T09:00:00Z", CheckOutcome.MET),
                        judged(100L, "2026-06-10T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(204L, "2026-06-09T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(205L, "2026-06-08T09:00:00Z", CheckOutcome.NOT_MET),
                        judged(206L, "2026-06-07T09:00:00Z", CheckOutcome.NOT_MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(naming, testing), properties);

        assertThat(group.support().opportunities()).isEqualTo(15);
    }

    @Test
    void shouldCountBothBundlesWhenTheGroupHasNoPracticeToWaitOn() {
        PracticeTrend group = GroupTrendAggregator.aggregate(List.of(), List.of(), properties);

        // A full current bundle of four, then a previous one of four.
        assertThat(group.support().opportunitiesUntilComparable()).isEqualTo(8);
    }

    @Test
    void shouldWaitOnThePracticeClosestToAComparison() {
        PracticeTrend two = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(1L, "2026-05-01T09:00:00Z", CheckOutcome.MET),
                        judged(2L, "2026-05-02T09:00:00Z", CheckOutcome.MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);
        PracticeTrend none =
                PracticeTrendCalculator.calculatePractice(List.of(), Instant.parse("2026-01-01T00:00:00Z"), properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(two, none), properties);

        assertThat(group.support().opportunitiesUntilComparable()).isEqualTo(6);
    }

    @Test
    void shouldCountWorkSeveralPracticesJudgedOnce() {
        // Pull request 2 is judged by both practices: the group was reviewed on three pieces of work, not four.
        PracticeTrend naming = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(1L, "2026-05-01T09:00:00Z", CheckOutcome.MET),
                        judged(2L, "2026-05-02T09:00:00Z", CheckOutcome.NOT_MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);
        PracticeTrend testing = PracticeTrendCalculator.calculatePractice(
                List.of(
                        judged(2L, "2026-05-02T09:00:00Z", CheckOutcome.MET),
                        judged(3L, "2026-05-03T09:00:00Z", CheckOutcome.MET),
                        noVerdict(4L, "2026-05-04T09:00:00Z")),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(naming, testing), properties);

        assertThat(group.support().reviewedWork()).isEqualTo(3);
        assertThat(group.support().standingWork()).isEqualTo(3);
        assertThat(group.support().reviewedWorkKind()).isNotNull();
    }

    @Test
    void shouldReadTheGroupsStandingWorkOffEveryPracticeNotOnlyTheComparedOnes() {
        List<CheckView> compared = new ArrayList<>();
        for (int day = 1; day <= 8; day++) {
            compared.add(judged(day, "2026-05-%02dT09:00:00Z".formatted(day), CheckOutcome.MET));
        }
        PracticeTrend full =
                PracticeTrendCalculator.calculatePractice(compared, Instant.parse("2026-01-01T00:00:00Z"), properties);
        PracticeTrend thin = PracticeTrendCalculator.calculatePractice(
                List.of(judged(50L, "2026-05-20T09:00:00Z", CheckOutcome.NOT_MET)),
                Instant.parse("2026-01-01T00:00:00Z"),
                properties);

        PracticeTrend group =
                GroupTrendAggregator.aggregate(List.of("naming", "testing"), List.of(full, thin), properties);

        assertThat(group.support().comparablePractices()).isEqualTo(1);
        assertThat(group.support().standingWork()).isEqualTo(5);
        assertThat(group.support().reviewedWork()).isEqualTo(9);
    }

    private PracticeTrend trend(BetaPosterior.Difference difference) {
        TrendSupport support = new TrendSupport(
                4,
                4,
                8,
                0,
                4,
                8,
                null,
                null,
                null,
                null,
                null,
                null,
                properties.getBundleSize(),
                properties.getRopeHalfWidth(),
                properties.getCredibilityThreshold());
        return new PracticeTrend(TrendDirection.UNCERTAIN, support, List.of(), Map.of(), difference);
    }
}
