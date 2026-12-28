package de.tum.cit.aet.hephaestus.practices.practice.dto;

import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFieldChangeDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What checks a practice now, and the change that waits for a publication or a use")
public record PracticeWorkflowDTO(
        @NonNull String practiceSlug,

        @NonNull PracticeState practiceState,

        @Schema(description = "The current version. Send it with each change") @NonNull
        String expectedVersionId,

        @Schema(description = "The version in use; absent for a draft practice") @Nullable
        PracticeVersionDTO current,

        @Schema(
                description = "The version that the request asks for, or else the newest one that was never in use;"
                        + " absent when none waits")
        @Nullable
        PracticeVersionDTO candidate,

        @Schema(description = "The version that was in use before the current one; use it to go back") @Nullable
        PracticeVersionDTO previousUse,

        @Schema(description = "The checks of the newest workflow packages that fit the item kind and the read sources")
        @NonNull
        List<WorkflowPackageDTO> choices,

        @Schema(
                description = "The instructions that the standard workflow follows: those of the candidate, or else of"
                        + " the current version; absent when the version has an old format")
        @Nullable
        String standardInstructions,

        @Schema(description = "What the candidate changes in the version in use") @NonNull
        List<PracticeFieldChangeDTO> changedFields,

        @Schema(description = "This practice first, then the others that share a workflow package with it") @NonNull
        List<PracticeWorkflowTargetDTO> targets) {
    public PracticeWorkflowDTO {
        choices = List.copyOf(choices);
        changedFields = List.copyOf(changedFields);
        targets = List.copyOf(targets);
    }
}
