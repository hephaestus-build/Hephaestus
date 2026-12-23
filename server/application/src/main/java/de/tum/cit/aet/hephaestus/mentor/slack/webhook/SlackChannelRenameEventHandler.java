package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * A public channel was renamed. Heals {@code slack_monitored_channel.channel_name} so the admin UI and audit trail
 * stop showing a stale name. Not a consent transition.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelRenameEventHandler extends SlackChannelLifecycleEventHandler {

    public SlackChannelRenameEventHandler(
            SlackChannelLifecycleService lifecycleService, EventPayloadDeserializer deserializer) {
        super("channel_rename", lifecycleService, deserializer);
    }

    @Override
    protected void handleEnvelope(JsonNode root, EventAttempt attempt) {
        lifecycleService.onRenamed(teamId(root), root.path("event"), attempt);
    }
}
