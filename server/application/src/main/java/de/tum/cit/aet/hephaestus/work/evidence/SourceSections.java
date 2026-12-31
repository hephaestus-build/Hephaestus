package de.tum.cit.aet.hephaestus.work.evidence;

import java.util.Map;

/**
 * The section of a pinned version in which each source stands ({@link SourceOperations.Section#scope()}). The owner of
 * a source declares its section, so no reader decides by the name of a source. A source without one stands in {@code
 * record}, the item itself.
 */
public interface SourceSections {
    Map<SourceKind, String> sections();

    /**
     * The section beside {@link #sections()} that holds the rest of a source. A practice that needs the complete source
     * needs it too. A practice that needs only the source can do without it.
     */
    default Map<SourceKind, String> rest() {
        return Map.of();
    }
}
