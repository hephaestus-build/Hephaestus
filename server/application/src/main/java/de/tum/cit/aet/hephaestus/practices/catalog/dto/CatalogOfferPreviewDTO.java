package de.tum.cit.aet.hephaestus.practices.catalog.dto;

import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticePackageChangesDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Only an instance admin sees the number of active team workspaces with a copy of this practice. */
public record CatalogOfferPreviewDTO(
        String slug,
        @Nullable PracticeDefinition shipped,
        PracticeDefinition current,
        PracticeDefinition offered,
        List<PracticeReleaseFieldDTO> fields,
        @Nullable WorkflowPackageDTO workflow,
        @Nullable PracticePackageChangesDTO packageChanges,
        long eligibleWorkspaceCount,
        String etag) {
    public CatalogOfferPreviewDTO {
        fields = List.copyOf(fields);
    }
}
