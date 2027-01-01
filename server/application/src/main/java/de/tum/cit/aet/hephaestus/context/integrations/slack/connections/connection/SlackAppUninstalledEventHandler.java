package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhooks.ingress.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Handles the notice that a team removed the app. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackAppUninstalledEventHandler extends ProviderEventHandling<JsonNode> {

    private final SlackBotTokenRevocationService removals;

    public SlackAppUninstalledEventHandler(SlackBotTokenRevocationService removals) {
        this.removals = removals;
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return "app_uninstalled";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        String teamId = SlackSubjectKeyDeriver.teamId(root);
        removals.onUninstall(
                delivery, teamId, eventName(), root.path("event_id").asString(""), attempt);
    }
}
