package de.tum.cit.aet.hephaestus.connections.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** What an Outline event is about, read from the event name in the delivery. */
@NamedInterface(name = "api", propagate = false)
public enum OutlineEventType {
    DOCUMENT("documents."),
    COLLECTION("collections.");

    /** The one key of all Outline events in the inbox. One handler takes them and reads the event name in the body. */
    public static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.OUTLINE, "document");

    private final String prefix;

    OutlineEventType(String prefix) {
        this.prefix = prefix;
    }

    /** The type of {@code event}, or empty for an event that Hephaestus does not handle. */
    public static Optional<OutlineEventType> of(String event) {
        return Arrays.stream(values())
                .filter(type -> event.startsWith(type.prefix))
                .findFirst();
    }
}
