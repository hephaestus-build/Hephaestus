package de.tum.cit.aet.hephaestus.reviews.review;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A saved comparison stays active until its last test ends. */
@NamedInterface(name = "review", propagate = false)
public record ActiveComparisonDTO(
        @NonNull UUID comparisonId,
        @NonNull Instant startedAt,
        @NonNull Boolean running,
        @NonNull List<Test> tests) {
    @NamedInterface(name = "review", propagate = false)
    @Schema(name = "ComparisonRunDTO")
    public record Test(
            @NonNull String state,
            @NonNull Instant startedAt,
            @Nullable Instant completedAt,
            @Nullable String hold,
            @Nullable Integer attempt,
            @Nullable String models,
            @Nullable Long tokens) {}
}
