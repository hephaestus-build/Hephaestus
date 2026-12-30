package de.tum.cit.aet.hephaestus.reviews.runtime;

import java.util.UUID;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record RunOutcomeDTO(
        @NonNull UUID target,
        @NonNull UUID run,
        long practiceId,
        long practiceVersionId,
        @NonNull String state,
        @Nullable String reason,
        @Nullable UUID resultId,
        @Nullable String verdict) {}
