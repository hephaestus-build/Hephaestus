package de.tum.cit.aet.hephaestus.practices.practice.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.NonNull;

@Schema(description = "A workflow package of this workspace and the check in it that belongs to the practice")
public record WorkflowChoiceDTO(
        @NonNull @NotNull @Pattern(regexp = PracticeTargetDTO.ID)
        String workflowVersionId,

        @NonNull @NotNull @Size(min = 1, max = 64) String practiceKey) {}
