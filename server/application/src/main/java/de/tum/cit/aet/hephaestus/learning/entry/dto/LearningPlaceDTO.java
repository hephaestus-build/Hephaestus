package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/** A place in an item of Context. It names no lines, because they move with each version of the item. */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record LearningPlaceDTO(
        @JsonProperty(required = true) @NotNull @Pattern(regexp = "[1-9][0-9]{0,17}")
        String itemId,

        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                nullable = true,
                description = "Such as a file or a heading")
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 64)
        @Storable
        String partType,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, description = "Only with a partType")
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 1024)
        @Storable
        String partKey) {
    public long item() {
        return Long.parseLong(itemId);
    }
}
