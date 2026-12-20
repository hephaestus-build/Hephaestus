package de.tum.cit.aet.hephaestus.workspaces.project;

import com.fasterxml.jackson.annotation.JsonCreator;

/** What a team decided about one problem of its submitted work. */
public enum TeamDecisionState {
    OPEN,
    ACTED_ON,
    DISMISSED;

    /**
     * Reads a state by its exact published name. Jackson's own enum reading also takes an ordinal, as a number or a
     * numeric string, which the published schema does not allow.
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static TeamDecisionState named(String name) {
        for (var state : values()) {
            if (state.name().equals(name)) return state;
        }
        throw new IllegalArgumentException("Unknown team decision state");
    }
}
