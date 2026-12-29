package de.tum.cit.aet.hephaestus.calibration.review.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** Rows follow the selected cases. A test is absent when that version has not run on the saved copy. */
@Schema(name = "PracticeComparisonMatrixDTO")
public record ComparisonMatrixDTO(
        @NonNull List<Row> rows, @NonNull List<Figures> totals) {
    @Schema(name = "ComparisonCaseDTO")
    public record Row(
            @NonNull UUID caseRef,
            @Nullable String workTitle,
            @Nullable ResultOutcome expected,
            @NonNull List<ComparisonDTO.Test> tests) {}

    /** Compare costs only when every selected case has a finished, priced test of both versions. */
    @Schema(name = "ComparisonFiguresDTO")
    public record Figures(
            @NonNull String practiceVersionId,
            @Nullable BigDecimal cost,
            @Nullable Long seconds,
            @Nullable BigDecimal costDifferencePerReview) {}

    public static ComparisonMatrixDTO of(List<Row> rows, List<String> versions) {
        var baseline = cost(rows, versions.getFirst());
        var totals = versions.stream()
                .map(version -> {
                    var cost = cost(rows, version);
                    var delta = cost == null || baseline == null
                            ? null
                            : cost.subtract(baseline).divide(BigDecimal.valueOf(rows.size()), 8, RoundingMode.HALF_UP);
                    var times = rows.stream()
                            .flatMap(row -> row.tests().stream())
                            .filter(test -> test.practiceVersionId().equals(version))
                            .map(ComparisonDTO.Test::elapsedSeconds)
                            .filter(Objects::nonNull)
                            .toList();
                    return new Figures(
                            version,
                            cost,
                            times.size() == rows.size()
                                    ? times.stream().mapToLong(Long::longValue).sum()
                                    : null,
                            delta);
                })
                .toList();
        return new ComparisonMatrixDTO(rows, totals);
    }

    private static @Nullable BigDecimal cost(List<Row> rows, String version) {
        var costs = rows.stream()
                .flatMap(row -> row.tests().stream())
                .filter(test -> test.practiceVersionId().equals(version) && test.elapsedSeconds() != null)
                .map(ComparisonDTO.Test::cost)
                .filter(Objects::nonNull)
                .toList();
        return costs.size() == rows.size() ? costs.stream().reduce(BigDecimal.ZERO, BigDecimal::add) : null;
    }
}
