package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Handles the notice that a team removed the app. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackAppUninstalledEventHandler implements ProviderEventHandler<JsonNode> {

    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "app_uninstalled");

    private final SlackBotTokenRevocationService removals;

    public SlackAppUninstalledEventHandler(SlackBotTokenRevocationService removals) {
        this.removals = removals;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public void handle(JsonNode root, EventAttempt attempt) {
        String teamId = SlackSubjectKeyDeriver.teamId(root);
        removals.onUninstall(teamId, KEY.eventType(), root.path("event_id").asString(""), attempt);
    }
}
