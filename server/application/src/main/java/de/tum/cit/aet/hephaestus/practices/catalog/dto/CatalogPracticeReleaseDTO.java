package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticePackageChangesDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record CatalogPracticeReleaseDTO(
        String practiceSlug,

        @Schema(pattern = "^[1-9][0-9]*$", requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        String currentVersionId,

        PracticeDefinition current,

        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, nullable = true) @Nullable
        PracticeDefinition base,

        PracticeDefinition offered,
        String offeredDigest,
        String etag,
        List<PracticeReleaseFieldDTO> fields,
        @Nullable WorkflowPackageDTO currentPackage,
        @Nullable WorkflowPackageDTO offeredPackage,
        long eligibleWorkspaceCount,

        @JsonInclude(JsonInclude.Include.NON_NULL) @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) @Nullable
        PracticePackageChangesDTO packageChanges) {
    public CatalogPracticeReleaseDTO {
        fields = List.copyOf(fields);
    }
}
