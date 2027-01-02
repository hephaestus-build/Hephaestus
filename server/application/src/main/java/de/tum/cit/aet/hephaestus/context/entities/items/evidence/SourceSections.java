package de.tum.cit.aet.hephaestus.context.entities.items.evidence;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import java.util.Map;

/**
 * The section of a pinned version in which each source stands ({@link SourceOperations.Section#scope()}). The owner of
 * a source declares its section, so no reader decides by the name of a source. A source without one stands in {@code
 * record}, the item itself.
 */
public interface SourceSections {
    /** The name is data from the integration. A valid name alone does not grant access. */
    static boolean validName(String name) {
        return !name.isBlank() && name.length() <= 512 && name.chars().noneMatch(Character::isISOControl);
    }

    Map<SourceKind, String> sections();

    /**
     * The section beside {@link #sections()} that holds the rest of a source. A practice that needs the complete source
     * needs it too. A practice that needs only the source can do without it.
     */
    default Map<SourceKind, String> rest() {
        return Map.of();
    }
}
