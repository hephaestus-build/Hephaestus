package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;
import java.util.Map;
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

    /**
     * A header of the earlier event of this workspace and provider that was handled on arrival and whose headers hold all
     * of {@code match}.
     */
    Optional<String> earlierHeader(Map<String, String> match, String name);
}
