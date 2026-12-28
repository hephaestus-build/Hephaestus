package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticePackageChangesDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.VersionWorkflowDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record PracticeReleaseProposalDTO(
        String practiceSlug,

        @Schema(pattern = "^[1-9][0-9]*$", requiredMode = Schema.RequiredMode.REQUIRED)
        String currentVersionId,

        PracticeDefinition current,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        PracticeDefinition base,

        PracticeDefinition offered,
        String offeredDigest,
        String etag,
        List<PracticeReleaseFieldDTO> fields,
        boolean pending,
        @Nullable VersionWorkflowDTO baseWorkflow,
        VersionWorkflowDTO currentWorkflow,
        VersionWorkflowDTO offeredWorkflow,
        PracticeReleaseChoice workflowChoice,
        PracticeDefinition merged,
        List<PracticeDefinitionField> displacedEdits,
        boolean guideChanged,
        boolean checkChanged,
        boolean mixed,
        boolean needsExpectation,
        TestState testState,
        List<PracticeReleasePreviewTargetDTO> targets,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @Nullable
        PracticePackageChangesDTO packageChanges) {
    public PracticeReleaseProposalDTO {
        fields = List.copyOf(fields);
        targets = List.copyOf(targets);
        displacedEdits = List.copyOf(displacedEdits);
    }
}
