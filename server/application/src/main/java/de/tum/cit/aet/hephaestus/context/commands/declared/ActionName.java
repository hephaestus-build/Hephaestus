package de.tum.cit.aet.hephaestus.context.commands.declared;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

/**
 * The name of an action, as an integration declares it. The outbox stores it with each action of the name, so a
 * declaration never renames it. A name that no integration of this build declares can still come from a stored row.
 */
public record ActionName(String value) implements Comparable<ActionName> {
    /** The outbox stores the name in a varchar(32). */
    public static final int MAX_LENGTH = 32;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public ActionName {
        Objects.requireNonNull(value);
        if (value.length() > MAX_LENGTH || !value.matches("[A-Z][A-Z0-9_]*"))
            throw new IllegalArgumentException("Invalid action name");
    }

    @JsonValue
    @Override
    public String value() {
        return value;
    }

    @Override
    public int compareTo(ActionName other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
