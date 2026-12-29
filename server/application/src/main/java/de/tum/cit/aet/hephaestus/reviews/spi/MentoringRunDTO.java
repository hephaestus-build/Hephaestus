package de.tum.cit.aet.hephaestus.reviews.spi;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** A run in the workspace log. The key identifies a run, not a conversation. */
public record MentoringRunDTO(
        @NonNull UUID id,
        @Nullable UUID reviewId,
        @NonNull Source source,
        @NonNull Status status,
        @NonNull Instant createdAt,
        @Nullable Instant startedAt,
        @Nullable Instant endedAt,
        @Nullable String participant,
        @Nullable String models,
        @Nullable BigDecimal cost) {
    @Schema(name = "MentoringRunSource")
    public enum Source {
        MESSAGE,
        REVIEW
    }

    @Schema(name = "MentoringRunStatus")
    public enum Status {
        QUEUED,
        RUNNING,
        COMPLETED,
        HANDED_OFF,
        CANCELLED,
        FAILED,
        ATTEMPTS_EXHAUSTED,
        NOT_STARTED,
        DEADLINE,
        AUTHORITY_CHANGED
    }
}
