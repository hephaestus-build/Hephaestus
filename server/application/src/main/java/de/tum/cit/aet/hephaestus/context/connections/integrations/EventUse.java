package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.springframework.modulith.NamedInterface;

/**
 * One event of a kind of item, in the words of its tool.
 *
 * @param oncePerVersion whether a version of the item has at most one event of this type. An event that can happen again
 *     at the same version, such as a review request, needs the tool's own identity of the event each time
 * @param byClock whether Hephaestus finds the event by its clock. No delivery and no sync reports it
 */
@NamedInterface(name = "integrations", propagate = false)
public record EventUse(String label, boolean oncePerVersion, boolean byClock) {
    public EventUse {
        if (label.isBlank()) throw new IllegalArgumentException("An event needs a label");
    }

    public static EventUse once(String label) {
        return new EventUse(label, true, false);
    }

    public static EventUse repeats(String label) {
        return new EventUse(label, false, false);
    }
}
