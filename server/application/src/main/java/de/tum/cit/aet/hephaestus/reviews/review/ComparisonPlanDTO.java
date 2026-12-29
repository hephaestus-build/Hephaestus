package de.tum.cit.aet.hephaestus.reviews.review;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "review", propagate = false)
public record ComparisonPlanDTO(
        @Nullable BigDecimal estimatedCost,
        @NonNull String currency,
        @NonNull List<Version> versions,
        @NonNull List<String> limitations) {
    @NamedInterface(name = "review", propagate = false)
    @Schema(name = "ComparisonPlanVersionDTO")
    public record Version(
            @NonNull String practiceVersionId,
            int version,
            @NonNull String scope,
            @NonNull String model) {}
}
