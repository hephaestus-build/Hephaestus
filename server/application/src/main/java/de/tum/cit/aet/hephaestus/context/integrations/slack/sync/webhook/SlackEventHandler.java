package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** Handles one type of Slack event with one call. */
public final class SlackEventHandler extends ProviderEventHandling<JsonNode> {
    private final String eventType;
    private final Handling handling;

    public SlackEventHandler(String eventType, Handling handling) {
        this.eventType = eventType;
        this.handling = handling;
    }

    @FunctionalInterface
    public interface Handling {
        void handle(Receiver receiver, String teamId, JsonNode root, EventSteps attempt);
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return eventType;
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        handling.handle(receiver(delivery), teamId(root), root, attempt);
    }

    public static Receiver receiver(Event event) {
        return new Receiver(Objects.requireNonNull(event.workspaceId()), Objects.requireNonNull(event.connectionId()));
    }

    public static String teamId(JsonNode root) {
        String team = root.path("team_id").asString("");
        return team.isBlank()
                ? root.path("authorizations").path(0).path("team_id").asString("")
                : team;
    }
}
