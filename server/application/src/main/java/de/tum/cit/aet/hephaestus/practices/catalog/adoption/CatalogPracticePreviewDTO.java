package de.tum.cit.aet.hephaestus.practices.catalog.adoption;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

public record CatalogPracticePreviewDTO(
        String slug,
        String kind,
        PracticeDefinition definition,
        @Nullable WorkflowPackageDTO workflowPackage,
        CatalogAdoptionAvailability availability,
        CatalogAdoptionGroupDTO group,

        @Schema(description = "The mode the practice follows after adoption. It sets none of its own.")
        FeedbackMode inheritedFeedbackMode,

        @Schema(description = "The level that the inherited mode comes from: the group, the workspace or the instance.")
        FeedbackModeSource inheritedFeedbackModeSource,

        @Schema(description = "Whether a copy of its feedback appears on the work after adoption.")
        boolean inheritedWorkCopyEnabled,

        String offeredDigest,
        String etag) {}
