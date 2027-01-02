package de.tum.cit.aet.hephaestus.reviews.runs.checks.trend;

import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.clean;
import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.noVerdict;
import static de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendChecks.problem;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.reviews.checks.trend.TrendProperties;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckView;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PracticeTrendTest {

    private static final Instant CUTOFF = Instant.parse("2026-01-01T00:00:00Z");
    private final TrendProperties properties = new TrendProperties();

    @Test
    void shouldCountBackFromTheNewestWhenAProblemEndsTheCleanRun() {
        CheckView older = clean(3L, "2026-05-03T09:00:00Z");
        CheckView newest = clean(4L, "2026-05-04T09:00:00Z");
        PracticeTrend.CleanWork cleanWork = trend(
                        clean(1L, "2026-05-01T09:00:00Z"), problem(2L, "2026-05-02T09:00:00Z"), older, newest)
                .cleanWork();

        assertThat(cleanWork.count()).isEqualTo(2);
        assertThat(cleanWork.decidedWork()).isEqualTo(4);
        assertThat(cleanWork.since()).isEqualTo(Instant.parse("2026-05-03T09:00:00Z"));
        assertThat(cleanWork.kind()).isEqualTo(new ItemKind("github.pull_request"));
        assertThat(cleanWork.reviewIds())
                .containsExactly(newest.check().reviewId(), older.check().reviewId());
    }

    @Test
    void shouldSkipAnOpportunityWhenItHasNoVerdict() {
        PracticeTrend.CleanWork cleanWork = trend(
                        clean(1L, "2026-05-01T09:00:00Z"),
                        noVerdict(2L, "2026-05-02T09:00:00Z"),
                        clean(3L, "2026-05-03T09:00:00Z"))
                .cleanWork();

        assertThat(cleanWork.count()).isEqualTo(2);
        assertThat(cleanWork.decidedWork()).isEqualTo(2);
        assertThat(cleanWork.since()).isEqualTo(Instant.parse("2026-05-01T09:00:00Z"));
    }

    @Test
    void shouldNameTheMajorityKindWhenTheCleanRunMixesKinds() {
        PracticeTrend.CleanWork cleanWork = trend(
                        clean(1L, "2026-05-01T09:00:00Z", new ItemKind("github.issue")),
                        clean(2L, "2026-05-02T09:00:00Z", new ItemKind("github.pull_request")),
                        clean(3L, "2026-05-03T09:00:00Z", new ItemKind("github.pull_request")))
                .cleanWork();

        assertThat(cleanWork.count()).isEqualTo(3);
        assertThat(cleanWork.kind()).isEqualTo(new ItemKind("github.pull_request"));
    }

    @Test
    void shouldHaveNoRunWhenTheNewestOpportunityRaisedAProblem() {
        PracticeTrend.CleanWork cleanWork = trend(
                        clean(1L, "2026-05-01T09:00:00Z"), problem(2L, "2026-05-02T09:00:00Z"))
                .cleanWork();

        assertThat(cleanWork.count()).isZero();
        assertThat(cleanWork.decidedWork()).isEqualTo(2);
        assertThat(cleanWork.kind()).isNull();
        assertThat(cleanWork.since()).isNull();
    }

    private PracticeTrend trend(CheckView... practiceChecks) {
        return PracticeTrendCalculator.calculatePractice(List.of(practiceChecks), CUTOFF, properties);
    }
}
