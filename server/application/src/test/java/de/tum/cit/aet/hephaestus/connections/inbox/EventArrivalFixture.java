package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;

/** What the inbox tells an admission about an event, for a test that has no inbox. */
public record EventArrivalFixture(long workspaceId, Instant receivedAt) implements EventArrival {
    public static EventArrivalFixture of(long workspaceId) {
        return new EventArrivalFixture(workspaceId, Instant.now());
    }
}
