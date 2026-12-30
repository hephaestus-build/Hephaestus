package de.tum.cit.aet.hephaestus.reviews.result.dto;

import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A recorded comparison on the same work. ABSENT has no later problem and identifies no cause. */
public record ResultFollowUpDTO(
        @NonNull UUID priorProblemId,
        @NonNull UUID resultId,
        @Nullable UUID problemId,
        @NonNull ProblemBaselineState comparison,
        @NonNull String itemVersion,
        @Nullable String reviewedHead,
        @NonNull Instant recordedAt) {}
