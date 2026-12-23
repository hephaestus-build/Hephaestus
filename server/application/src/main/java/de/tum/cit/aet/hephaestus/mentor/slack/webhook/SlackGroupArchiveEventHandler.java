package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** A private channel was archived: {@code ACTIVE → PAUSED} (an archived channel receives no further messages). */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackGroupArchiveEventHandler extends SlackChannelLifecycleEventHandler {

    public SlackGroupArchiveEventHandler(
            SlackChannelLifecycleService lifecycleService, EventPayloadDeserializer deserializer) {
        super("group_archive", lifecycleService, deserializer);
    }

    @Override
    protected void handleEnvelope(JsonNode root, EventAttempt attempt) {
        lifecycleService.onArchived(teamId(root), root.path("event"), attempt);
    }
}
