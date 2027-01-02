package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkCheckRunsDTO(
        @NonNull String sha,
        @NonNull Instant observedAt,
        @NonNull Boolean complete,
        @NonNull List<WorkCheckRunDTO> runs) {
    public record WorkCheckRunDTO(
            @NonNull String name,
            @Nullable String group,
            @NonNull String state,
            @NonNull Boolean finished,
            @Nullable Instant startedAt,
            @Nullable Instant finishedAt,
            @Nullable String url) {}
}
