package de.tum.cit.aet.hephaestus.connections.slack;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.api.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.provider.IntegrationMessageHandler;
import de.tum.cit.aet.hephaestus.connections.provider.PayloadParsingException;
import java.io.IOException;
import tools.jackson.databind.JsonNode;

/** Hands a notice that the app or its bot token is gone to {@link SlackUninstallService}, which asks Slack. */
abstract class AbstractSlackRemovalMessageHandler implements IntegrationMessageHandler {

    private final EventTypeKey key;
    private final SlackUninstallService removals;
    private final EventPayloadDeserializer deserializer;

    AbstractSlackRemovalMessageHandler(
            String eventType, SlackUninstallService removals, EventPayloadDeserializer deserializer) {
        this.key = new EventTypeKey(IntegrationKind.SLACK, eventType);
        this.removals = removals;
        this.deserializer = deserializer;
    }

    @Override
    public EventTypeKey key() {
        return key;
    }

    @Override
    public void onMessage(ProviderEvent event) {
        JsonNode root;
        try {
            root = deserializer.deserialize(event, JsonNode.class);
        } catch (IOException e) {
            throw new PayloadParsingException(
                    "Payload parsing failed for Slack subject: " + sanitizeForLog(event.subject()), e);
        }
        String teamId = SlackSubjectKeyDeriver.teamId(root);
        if (concernsTheBot(teamId, root)) {
            removals.onUninstall(teamId, key.eventType(), root.path("event_id").asString(""));
        }
    }

    /** False for a notice that leaves the app installed. */
    boolean concernsTheBot(String teamId, JsonNode root) {
        return true;
    }
}
