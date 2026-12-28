package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.dto.ValidPracticeSlug;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.jspecify.annotations.NonNull;

@Schema(description = "Another practice that uses the same workflow package and gets a draft with the changed one")
public record SharedWorkflowTargetDTO(
        @NonNull @NotNull @ValidPracticeSlug String practiceSlug,

        @Schema(description = "The current version of that practice that the admin saw")
        @NonNull
        @NotNull
        @Pattern(regexp = PracticeTargetDTO.ID)
        String expectedVersionId) {}
