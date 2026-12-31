package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeDefinitionInputDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** @param shared null for none */
@Schema(
        description =
                "A draft of a practice: either the files of its folder, or an edit of a version with instructions,"
                        + " a definition or a workflow package")
public record SavePracticeDraftRequestDTO(
        @Schema(
                description = "The current version of the practice that the draft is based on. Leave it out only for a"
                        + " practice that is new")
        @Pattern(regexp = PracticeTargetDTO.ID)
        @Nullable
        String expectedVersionId,

        @Schema(
                description = "File contents by path, such as practice.md, guide.md, visual.svg,"
                        + " figures/<name>.svg and workflow.ts and its TypeScript imports. Without a workflow package, Hephaestus"
                        + " follows the instructions in practice.md")
        @Size(min = 1, max = PracticeFileCheckRequestDTO.MAX_FILES)
        @Nullable
        Map<@Size(max = 128) String, @NotNull @Size(max = 786_432) String> files,

        @Schema(
                description = "The version that an edit starts from, such as a draft. Without it, the edit starts from"
                        + " the current version")
        @Pattern(regexp = PracticeTargetDTO.ID)
        @Nullable
        String baseVersionId,

        @Schema(description = "The whole definition. Without it, the draft keeps the definition of its base")
        @Valid
        @Nullable
        PracticeDefinitionInputDTO definition,

        @Schema(
                description = "Instructions for the standard workflow. They replace the criteria, and the draft then"
                        + " names no workflow package")
        @Size(min = 1)
        @Nullable
        String instructions,

        @Schema(description = "The workflow package that checks the practice instead of the instructions")
        @Valid
        @Nullable
        WorkflowChoiceDTO workflow,

        @Schema(
                description = "The other practices that also get a draft with this workflow package. Each keeps its own"
                        + " definition")
        @Size(max = UsePracticeVersionsRequestDTO.MAX_TARGETS)
        @Nullable
        List<@NotNull @Valid SharedWorkflowTargetDTO> shared,

        @Nullable @Valid WorkflowBaseDTO workflowBase) {
    public record WorkflowBaseDTO(
            @Nullable @Pattern(regexp = PracticeTargetDTO.ID)
            String expectedVersion,

            @NotNull @PositiveOrZero Long draftRevision,
            @NotNull @Size(max = 512) Map<String, @NotNull @Pattern(regexp = PracticeTargetDTO.ID) String> practices) {}
}
