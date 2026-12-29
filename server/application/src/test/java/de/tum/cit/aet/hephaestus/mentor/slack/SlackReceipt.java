package de.tum.cit.aet.hephaestus.mentor.slack;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission;
import java.time.Instant;
import java.util.Optional;
import tools.jackson.databind.JsonNode;

/** A click in a test without the inbox. */
public record SlackReceipt(long connectionId, long rowId) implements EventAdmission.Receipt {
    public static Event click(long workspaceId, JsonNode payload, Instant receivedAt) {
        return new Event("slack", "block_actions", workspaceId, receivedAt, payload.toString(), null);
    }

    @Override
    public Optional<String> earlierAuthor(String producer, String resource) {
        return Optional.empty();
    }
}
