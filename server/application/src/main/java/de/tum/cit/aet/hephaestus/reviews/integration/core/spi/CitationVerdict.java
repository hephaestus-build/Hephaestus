package de.tum.cit.aet.hephaestus.reviews.integration.core.spi;

import de.tum.cit.aet.hephaestus.work.evidence.ElementAnchor;
import java.util.List;
import java.util.Map;

/**
 * What a {@link CitationVerifier} found. A citation is verified only if there is no refusal. An anchor is keyed by
 * the index of its {@link CitationToCheck}.
 */
public record CitationVerdict(List<CitationRefusal> refusals, Map<Integer, ElementAnchor> anchors) {
    public CitationVerdict {
        refusals = List.copyOf(refusals);
        anchors = Map.copyOf(anchors);
    }

    public static CitationVerdict refused(List<CitationRefusal> refusals) {
        return new CitationVerdict(refusals, Map.of());
    }
}
