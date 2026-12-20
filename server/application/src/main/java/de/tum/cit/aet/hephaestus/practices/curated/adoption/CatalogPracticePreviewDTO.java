package de.tum.cit.aet.hephaestus.practices.curated.adoption;

import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackModeSource;
import io.swagger.v3.oas.annotations.media.Schema;

public record CatalogPracticePreviewDTO(
        String slug,
        String kind,
        PracticeDefinition definition,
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
