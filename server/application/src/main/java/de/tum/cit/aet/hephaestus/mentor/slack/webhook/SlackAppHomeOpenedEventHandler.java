package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.onboarding.SlackAppHomeService;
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
public class SlackAppHomeOpenedEventHandler implements ProviderEventHandler<JsonNode> {

    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "app_home_opened");

    private final SlackAppHomeService appHomeService;

    public SlackAppHomeOpenedEventHandler(SlackAppHomeService appHomeService) {
        this.appHomeService = appHomeService;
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
        JsonNode event = root.path("event");
        if ("home".equals(event.path("tab").asString("home"))) {
            appHomeService.onHomeOpened(
                    SlackEventHandler.teamId(root), event.path("user").asString(""));
        }
    }
}
