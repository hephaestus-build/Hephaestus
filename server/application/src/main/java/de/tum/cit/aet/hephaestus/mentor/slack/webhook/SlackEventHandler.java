package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import tools.jackson.databind.JsonNode;

/** Handles one type of Slack event with one call. */
record SlackEventHandler(String eventType, Handling handling) implements ProviderEventHandler<JsonNode> {

    @FunctionalInterface
    interface Handling {
        void handle(String teamId, JsonNode root, EventAttempt attempt);
    }

    @Override
    public EventTypeKey key() {
        return new EventTypeKey(IntegrationKind.SLACK, eventType);
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public void handle(JsonNode root, EventAttempt attempt) {
        handling.handle(teamId(root), root, attempt);
    }

    static String teamId(JsonNode root) {
        String team = root.path("team_id").asString("");
        return team.isBlank()
                ? root.path("authorizations").path(0).path("team_id").asString("")
                : team;
    }
}
