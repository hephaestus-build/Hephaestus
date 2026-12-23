package de.tum.cit.aet.hephaestus.mentor.slack.interactivity;

import de.tum.cit.aet.hephaestus.connections.inbox.EventArrival;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** What the inbox tells the handler about a click, for a test that has no inbox. */
public record ClickArrival(long workspaceId, long connectionId, long rowId, Instant receivedAt)
        implements EventArrival {
    public static ClickArrival of(long workspaceId) {
        return new ClickArrival(workspaceId, 1, 1, Instant.now());
    }

    @Override
    public Optional<String> earlierHeader(Map<String, String> match, String name) {
        return Optional.empty();
    }
}
