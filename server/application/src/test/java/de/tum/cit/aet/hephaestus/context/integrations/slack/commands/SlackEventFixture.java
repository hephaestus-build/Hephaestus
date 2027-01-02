package de.tum.cit.aet.hephaestus.context.integrations.slack.commands;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** A click in a test without the inbox. */
public final class SlackEventFixture {
    private SlackEventFixture() {}

    public static Event click(long workspaceId, JsonNode payload, Instant receivedAt) {
        return new Event("slack", "block_actions", workspaceId, receivedAt, payload.toString(), null, null);
    }
}
