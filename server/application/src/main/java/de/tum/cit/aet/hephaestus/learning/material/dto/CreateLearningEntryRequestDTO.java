package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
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
        @JsonProperty(required = true) @NotNull LearningKind kind,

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

        @Schema(description = "The competencies that new material explains. It comes last in each of them")
        @JsonProperty(required = true)
        @NotNull
        @Size(max = 200)
        List<@NotNull @ValidLearningKey String> competencies,

        @JsonProperty(required = true) @NotNull @Valid LearningContentDTO content)
        implements ClosedPracticeInput {
    public CreateLearningEntryRequestDTO {
        competencies = List.copyOf(competencies);
    }
}
