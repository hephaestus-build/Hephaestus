package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.Set;

/** Kind-specific citation and claim-basis checks. Core performs the generic checks itself.
 * This port keeps provider implementations outside the review pipeline, which cannot import adapter types. */
public interface CitationVerifier {
    Set<ItemKind> kinds();

    /**
     * Checks captured side, commit and change-basis references, and names the element that each citation of a team
     * version cites. No refusal means verified.
     */
    CitationVerdict verify(CitationCheck check);

    /** Whether a verified citation shows a changed line or a changed file's heading when it has no text lines. */
    default boolean hasChangedWork(CitationCheck check) {
        return hasChangedLine(check);
    }

    /** Whether any verified citation intersects a line that the pinned change adds or removes. */
    default boolean hasChangedLine(CitationCheck check) {
        return false;
    }
}
