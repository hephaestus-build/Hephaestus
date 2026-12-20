package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelLifecycleService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** The deletion event for a public Slack channel. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelDeletedMessageHandler extends AbstractSlackChannelDeletionMessageHandler {

    public SlackChannelDeletedMessageHandler(
            SlackChannelLifecycleService lifecycleService, EventPayloadDeserializer deserializer) {
        super("channel_deleted", lifecycleService, deserializer);
    }
}
