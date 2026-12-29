package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;
import java.util.Set;

/** What a review of the item kind can do. */
public record ReviewCapabilities(
        List<ReviewLimitation> reviewLimitations,
        List<ReviewStateDimension> reviewOnStateDimensions,
        Set<String> appliesWhenSupportedAspects,
        Set<String> appliesWhenEvidenceCollections,
        Set<ItemKind> scanItemKinds) {
    public ReviewCapabilities {
        reviewLimitations = List.copyOf(reviewLimitations);
        reviewOnStateDimensions = List.copyOf(reviewOnStateDimensions);
        appliesWhenSupportedAspects = Set.copyOf(appliesWhenSupportedAspects);
        appliesWhenEvidenceCollections = Set.copyOf(appliesWhenEvidenceCollections);
        scanItemKinds = Set.copyOf(scanItemKinds);
    }
}
