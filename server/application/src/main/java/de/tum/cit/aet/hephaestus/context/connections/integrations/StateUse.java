package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One state of a kind of item, in the words of its tool.
 *
 * @param state stable, for addresses and filters
 * @param open whether work in this state is not finished
 * @param waitsFor which people of the item have the next step; null if it waits for nobody
 */
@NamedInterface(name = "integrations", propagate = false)
public record StateUse(
        String state, String label, boolean open, @Nullable WaitsFor waitsFor) {
    public StateUse {
        if (!state.matches("[a-z][a-z_]*") || label.isBlank() || (!open && waitsFor != null))
            throw new IllegalArgumentException("Invalid state");
    }

    public static StateUse open(String state, String label, @Nullable WaitsFor waitsFor) {
        return new StateUse(state, label, true, waitsFor);
    }

    public static StateUse finished(String state, String label) {
        return new StateUse(state, label, false, null);
    }

    public enum WaitsFor {
        AUTHOR,
        REVIEWER,
        ASSIGNEE,
    }
}
