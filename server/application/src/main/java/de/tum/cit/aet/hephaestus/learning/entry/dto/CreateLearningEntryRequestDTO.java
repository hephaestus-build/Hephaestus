package de.tum.cit.aet.hephaestus.learning.entry.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.web.ClosedInput;
import de.tum.cit.aet.hephaestus.platform.web.Storable;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CreateLearningEntryRequestDTO(
        @JsonProperty(required = true) @ValidLearningKey String key,
        @JsonProperty(required = true) @NotNull LearningType type,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 64)
        @Storable
        String icon,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true)
        @JsonProperty(required = true)
        @Nullable
        @Size(min = 1, max = 32)
        @Storable
        String color,

        @Schema(description = "The keys of the entries that it helps with. It comes last in each of them")
        @JsonProperty(required = true)
        @NotNull
        @Size(max = 200)
        List<@NotNull @ValidLearningKey String> helpsWith,

        @JsonProperty(required = true) @NotNull @Valid LearningContentDTO content)
        implements ClosedInput {
    public CreateLearningEntryRequestDTO {
        helpsWith = List.copyOf(helpsWith);
    }
}
