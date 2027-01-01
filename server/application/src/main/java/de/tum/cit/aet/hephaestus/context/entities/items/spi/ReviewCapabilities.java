package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Set;

/** What a review of the item kind can do. */
public record ReviewCapabilities(
        List<ReviewLimitation> reviewLimitations,
        List<ReviewStateDimension> reviewOnStateDimensions,
        Set<String> appliesWhenSupportedAspects,
        Set<String> appliesWhenEvidenceCollections) {
    public ReviewCapabilities {
        reviewLimitations = List.copyOf(reviewLimitations);
        reviewOnStateDimensions = List.copyOf(reviewOnStateDimensions);
        appliesWhenSupportedAspects = Set.copyOf(appliesWhenSupportedAspects);
        appliesWhenEvidenceCollections = Set.copyOf(appliesWhenEvidenceCollections);
    }
}
