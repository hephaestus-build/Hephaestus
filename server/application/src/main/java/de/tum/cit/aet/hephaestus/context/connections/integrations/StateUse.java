package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One state of a kind of item, in the words of its tool.
 *
 * @param code stable, for addresses and filters
 * @param open whether work in this state is not finished
 * @param waitsFor which people of the item have the next step; null if it waits for nobody
 */
@NamedInterface(name = "integrations", propagate = false)
public record StateUse(
        String code, String label, boolean open, @Nullable WaitsFor waitsFor) {
    public StateUse {
        if (!code.matches("[a-z][a-z_]*") || label.isBlank() || (!open && waitsFor != null))
            throw new IllegalArgumentException("Invalid state");
    }

    public static StateUse open(String code, String label, @Nullable WaitsFor waitsFor) {
        return new StateUse(code, label, true, waitsFor);
    }

    public static StateUse finished(String code, String label) {
        return new StateUse(code, label, false, null);
    }

    public enum WaitsFor {
        AUTHOR,
        REVIEWER,
        ASSIGNEE,
    }
}
