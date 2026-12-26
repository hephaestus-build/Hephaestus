package de.tum.cit.aet.hephaestus.connections.inbox;

import java.time.Instant;
import java.util.Optional;

/** What the inbox tells an admission about an event, for a test that has no inbox. */
public record EventArrivalFixture(long workspaceId, long connectionId, long rowId, Instant receivedAt)
        implements EventArrival {
    public static EventArrivalFixture of(long workspaceId) {
        return new EventArrivalFixture(workspaceId, 1, 1, Instant.now());
    }

    @Override
    public Optional<String> earlierAuthor(String producer, String resource) {
        return Optional.empty();
    }
}
