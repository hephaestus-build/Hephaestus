package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.event.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelLifecycleService;

abstract class SlackChannelLifecycleEventHandler extends AbstractSlackEnvelopeHandler {

    protected final SlackChannelLifecycleService lifecycleService;

    SlackChannelLifecycleEventHandler(
            String eventType, SlackChannelLifecycleService lifecycleService, EventPayloadDeserializer deserializer) {
        super(eventType, deserializer);
        this.lifecycleService = lifecycleService;
    }
}
