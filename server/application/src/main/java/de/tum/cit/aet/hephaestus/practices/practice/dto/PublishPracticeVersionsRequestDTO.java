package de.tum.cit.aet.hephaestus.practices.practice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(description = "The versions to publish. Either all of them are published, or none")
public record PublishPracticeVersionsRequestDTO(
        @NonNull @NotNull @Size(min = 1, max = UsePracticeVersionsRequestDTO.MAX_TARGETS)
        List<@NotNull @Valid PublishTargetDTO> targets,

        @Schema(description = "An admin confirmed to publish a changed check that no test answered")
        boolean confirmNotTested) {}
