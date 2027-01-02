package de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.LineageKind;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record ReviewLineageFilterParams(
        @NotNull LineageKind kind,
        @Nullable Long itemId,
        @Nullable UUID reviewId,
        @Nullable UUID checkId,
        @Nullable UUID problemId,
        @Nullable UUID feedbackId) {}
