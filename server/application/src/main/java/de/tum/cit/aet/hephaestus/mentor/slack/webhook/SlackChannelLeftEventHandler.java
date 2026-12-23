package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The bot was removed from a public channel: {@code ACTIVE → PAUSED} (nothing is being read from it anymore). */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelLeftEventHandler extends SlackChannelLifecycleEventHandler {

    public SlackChannelLeftEventHandler(
            SlackChannelLifecycleService lifecycleService, EventPayloadDeserializer deserializer) {
        super("channel_left", lifecycleService, deserializer);
    }

    @Override
    protected void handleEnvelope(JsonNode root, EventAttempt attempt) {
        lifecycleService.onBotRemoved(teamId(root), root.path("event"), attempt);
    }
}
