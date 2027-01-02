package de.tum.cit.aet.hephaestus.context.integrations.slack.commands.onboarding;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackEventHandler;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Renders Slack App Home from the unified Slack event stream. The Messages tab needs nothing: its suggested prompts
 * are static in the app manifest ({@code agent_view.suggested_prompts}).
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackAppHomeOpenedEventHandler extends ProviderEventHandling<JsonNode> {

    private final SlackAppHomeService appHomeService;

    public SlackAppHomeOpenedEventHandler(SlackAppHomeService appHomeService) {
        this.appHomeService = appHomeService;
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return "app_home_opened";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        JsonNode event = root.path("event");
        if ("home".equals(event.path("tab").asString("home"))) {
            appHomeService.onHomeOpened(
                    SlackEventHandler.receiver(delivery).workspaceId(),
                    SlackEventHandler.teamId(root),
                    event.path("user").asString(""));
        }
    }
}
