package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;
import org.springframework.modulith.NamedInterface;

/** What the inbox knows about an event that arrives for one active connection. */
@NamedInterface(name = "inbox", propagate = false)
public interface EventArrival {
    long workspaceId();

    Instant receivedAt();
}
