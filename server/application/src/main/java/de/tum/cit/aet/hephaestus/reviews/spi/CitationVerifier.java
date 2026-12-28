package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;

/** Kind-specific citation and claim-basis checks. Core performs the generic checks itself.
 * This port keeps provider implementations outside the review pipeline, which cannot import adapter types. */
public interface CitationVerifier {
    Set<ItemKind> kinds();

    /**
     * Checks captured side, commit and change-basis references, and names the element that each citation of a board
     * version cites. No refusal means verified.
     */
    CitationVerdict verify(CitationCheck check);
}
