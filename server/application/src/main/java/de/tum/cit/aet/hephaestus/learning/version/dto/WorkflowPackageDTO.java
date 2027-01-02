package de.tum.cit.aet.hephaestus.learning.version.dto;

import de.tum.cit.aet.hephaestus.learning.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.learning.contract.WorkflowMetaDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "One version of a workflow package, and the check in it that belongs to the practice")
public record WorkflowPackageDTO(
        @NonNull String workflowVersionId,

        @Schema(description = "The key of the package in its workspace. The versions of one package share it") @NonNull
        String key,

        int version,

        @NonNull String name,

        @Schema(description = "The key of the check for this practice in the package") @NonNull
        String practiceKey,

        @Schema(description = "What each step does, in words for a person") @NonNull
        List<String> steps,

        @Nullable WorkflowContentDTO content) {
    public WorkflowPackageDTO {
        steps = List.copyOf(steps);
    }

    public static WorkflowPackageDTO of(PinnedWorkflow pinned) {
        var workflow = pinned.workflow();
        var meta = workflow.content().meta();
        return new WorkflowPackageDTO(
                Long.toString(workflow.id()),
                workflow.key(),
                workflow.version(),
                workflow.name(),
                pinned.practiceKey(),
                meta == null
                        ? List.of()
                        : meta.phases().stream()
                                .map(WorkflowMetaDTO.PhaseDTO::title)
                                .toList(),
                workflow.content());
    }
}
