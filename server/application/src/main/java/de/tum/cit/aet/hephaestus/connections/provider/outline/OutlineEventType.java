package de.tum.cit.aet.hephaestus.connections.provider.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import java.util.Arrays;
import java.util.Optional;

/** What an Outline event is about, read from the event name in the delivery. */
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
