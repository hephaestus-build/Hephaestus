package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

public record ItemEventName(String value) {
    public static final int MAX_LENGTH = 128;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public ItemEventName {
        Objects.requireNonNull(value);
        if (value.length() > MAX_LENGTH || !value.matches("[a-z][a-z0-9_]*[.][a-z][a-z0-9_]*[.][a-z][a-z0-9_]*"))
            throw new IllegalArgumentException("Invalid item event name");
    }

    /**
     * The follow-up occasion of a review that ended owing practices: Hephaestus records it, no provider does. It selects
     * no practice itself, so its readiness edge measures only the carried ones.
     */
    public static ItemEventName carried(ItemKind kind) {
        return new ItemEventName(kind.value() + ".carried");
    }

    /** The event a practice selects, independent of how the integration names the change. */
    public String common() {
        var event = value.substring(value.lastIndexOf('.') + 1);
        return switch (event) {
            case "ready" -> "ready_for_review";
            case "synchronized", "updated" -> "new_version";
            default -> event;
        };
    }

    /** The kind of the item that the event is about. */
    public ItemKind kind() {
        return new ItemKind(value.substring(0, value.lastIndexOf('.')));
    }

    @JsonValue
    @Override
    public String value() {
        return value;
    }
}
