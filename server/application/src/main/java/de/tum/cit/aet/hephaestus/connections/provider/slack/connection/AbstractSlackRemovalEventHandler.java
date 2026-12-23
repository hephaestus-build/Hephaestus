package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSubjectKeyDeriver;
import java.io.IOException;
import tools.jackson.databind.JsonNode;

/** Hands a notice that the app or its bot token is gone to {@link SlackBotTokenRevocationService}, which asks Slack. */
abstract class AbstractSlackRemovalEventHandler implements ProviderEventHandler {

    private final EventTypeKey key;
    private final SlackBotTokenRevocationService removals;
    private final EventPayloadDeserializer deserializer;

    AbstractSlackRemovalEventHandler(
            String eventType, SlackBotTokenRevocationService removals, EventPayloadDeserializer deserializer) {
        this.key = new EventTypeKey(IntegrationKind.SLACK, eventType);
        this.removals = removals;
        this.deserializer = deserializer;
    }

    @Override
    public EventTypeKey key() {
        return key;
    }

    @Override
    public void onMessage(ProviderEvent event, EventAttempt attempt) {
        JsonNode root;
        try {
            root = deserializer.deserialize(event, JsonNode.class);
        } catch (IOException e) {
            throw new PayloadParsingException(
                    "Payload parsing failed for Slack subject: " + sanitizeForLog(event.subject()), e);
        }
        String teamId = SlackSubjectKeyDeriver.teamId(root);
        if (concernsTheBot(teamId, root)) {
            removals.onUninstall(teamId, key.eventType(), root.path("event_id").asString(""), attempt);
        }
    }

    /** False for a notice that leaves the app installed. */
    boolean concernsTheBot(String teamId, JsonNode root) {
        return true;
    }
}
