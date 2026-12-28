package de.tum.cit.aet.hephaestus.agentruns.run;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A run in the workspace log. The key identifies a run, not a conversation. */
@NamedInterface(name = "runs", propagate = false)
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
    @NamedInterface(name = "runs", propagate = false)
    @Schema(name = "MentoringRunSource")
    public enum Source {
        MESSAGE,
        REVIEW
    }

    @NamedInterface(name = "runs", propagate = false)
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
