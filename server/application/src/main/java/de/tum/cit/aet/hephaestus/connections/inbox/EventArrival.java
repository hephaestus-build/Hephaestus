package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** What the inbox knows about an event that arrives for one active connection. */
@NamedInterface(name = "inbox", propagate = false)
public interface EventArrival {
    long workspaceId();

    long connectionId();

    /** The row of the inbox. It has no content yet. */
    long rowId();

    Instant receivedAt();

    /** The verified author of the first message that this producer handled for the resource. */
    Optional<String> earlierAuthor(String producer, String resource);
}
