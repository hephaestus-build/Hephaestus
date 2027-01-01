package de.tum.cit.aet.hephaestus.learning.material.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.learning.version.ClosedPracticeInput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

public record ChangeKeysRequestDTO(
        @Schema(description = "The keys as the admin saw them")
        @JsonProperty(required = true)
        @NotNull
        @Size(max = 1000)
        List<@NotNull @ValidLearningKey String> from,

        @Schema(description = "The keys as they shall be") @JsonProperty(required = true) @NotNull @Size(max = 1000)
        List<@NotNull @ValidLearningKey String> to)
        implements ClosedPracticeInput {
    public ChangeKeysRequestDTO {
        from = List.copyOf(from);
        to = List.copyOf(to);
    }
}
