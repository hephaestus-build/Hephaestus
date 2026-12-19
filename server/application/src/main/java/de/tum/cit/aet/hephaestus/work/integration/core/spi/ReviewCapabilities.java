package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.List;
import java.util.Set;

/**
 * What a review of the item kind can do.
 *
 * @param toolReadSources the sources that a review session reads only with its tools, such as a checkout: no brief
 *     holds them, so a practice that asks questions cannot read them
 */
public record ReviewCapabilities(
        List<ReviewLimitation> reviewLimitations,
        List<ReviewStateDimension> reviewOnStateDimensions,
        Set<String> appliesWhenSupportedAspects,
        Set<String> appliesWhenEvidenceCollections,
        Set<ItemKind> scanItemKinds,
        Set<SourceKind> toolReadSources) {
    public ReviewCapabilities {
        reviewLimitations = List.copyOf(reviewLimitations);
        reviewOnStateDimensions = List.copyOf(reviewOnStateDimensions);
        appliesWhenSupportedAspects = Set.copyOf(appliesWhenSupportedAspects);
        appliesWhenEvidenceCollections = Set.copyOf(appliesWhenEvidenceCollections);
        scanItemKinds = Set.copyOf(scanItemKinds);
        toolReadSources = Set.copyOf(toolReadSources);
    }
}
