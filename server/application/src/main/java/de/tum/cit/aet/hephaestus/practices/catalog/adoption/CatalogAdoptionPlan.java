package de.tum.cit.aet.hephaestus.practices.catalog.adoption;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.practices.practice.GroupDefinition;
import de.tum.cit.aet.hephaestus.practices.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.practices.version.dto.WorkflowPackageDTO;
import org.jspecify.annotations.Nullable;

public record CatalogAdoptionPlan(
        String slug,
        CatalogPracticeDocument document,
        @Nullable WorkflowPackageDTO workflowPackage,
        CatalogAdoptionAvailability availability,
        CatalogGroupDisposition groupDisposition,
        @Nullable String groupSlug,
        @Nullable GroupDefinition groupDefinition,
        int groupPosition,
        FeedbackMode inheritedFeedbackMode,
        FeedbackModeSource inheritedFeedbackModeSource,
        boolean inheritedWorkCopyEnabled,
        String offeredDigest,
        String etag) {
    static CatalogAdoptionPlan create(
            String slug,
            CatalogPracticeDocument document,
            @Nullable WorkflowPackageDTO workflowPackage,
            CatalogAdoptionAvailability availability,
            CatalogGroupDisposition disposition,
            @Nullable String groupSlug,
            @Nullable GroupDefinition group,
            int position,
            FeedbackMode inheritedMode,
            FeedbackModeSource inheritedSource,
            boolean inheritedWorkCopy,
            String offeredDigest) {
        String tag = new CanonicalDigest()
                .add(slug)
                .add(offeredDigest)
                .add(availability.name())
                .add(disposition.name())
                .addNullable(groupSlug)
                .addNullable(group == null ? null : group.name())
                .addNullable(group == null ? null : group.description())
                .addNullable(group == null ? null : group.icon())
                .addNullable(group == null ? null : group.color())
                .addInt(position)
                .add(inheritedMode.name())
                .add(inheritedSource.name())
                .addInt(inheritedWorkCopy ? 1 : 0)
                .hex();
        return new CatalogAdoptionPlan(
                slug,
                document,
                workflowPackage,
                availability,
                disposition,
                groupSlug,
                group,
                position,
                inheritedMode,
                inheritedSource,
                inheritedWorkCopy,
                offeredDigest,
                tag);
    }

    public CatalogPracticePreviewDTO preview() {
        return new CatalogPracticePreviewDTO(
                slug,
                document.kind().value(),
                document.definition(),
                workflowPackage,
                availability,
                new CatalogAdoptionGroupDTO(groupDisposition, groupSlug, groupDefinition),
                inheritedFeedbackMode,
                inheritedFeedbackModeSource,
                inheritedWorkCopyEnabled,
                offeredDigest,
                EntityTagPrecondition.format(etag));
    }
}
