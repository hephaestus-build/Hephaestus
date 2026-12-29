package de.tum.cit.aet.hephaestus.work.activity.overview;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

public record WorkEventPage(
        @Size(max = 128) @Nullable String cursor,

        @Schema(defaultValue = "50") @Min(1) @Max(50) @Nullable
        Integer size) {
    int pageSize() {
        return size == null ? 50 : size;
    }
}
