package de.tum.cit.aet.hephaestus.reviews.runtime;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/** The original stored text, or the reason it can no longer be opened. */
public record RunDetailDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NonNull
        String state,

        @Nullable String value,
        @Nullable RunFailureDTO failure) {
    public RunDetailDTO(String state, @Nullable String value) {
        this(state, value, null);
    }
}
