package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.webhook;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelJoinNoticeHandler;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Posts just-in-time consent notices for new channel members. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackMemberJoinedChannelEventHandler extends ProviderEventHandling<JsonNode> {

    private static final Duration MAX_NOTICE_EVENT_AGE = Duration.ofMinutes(10);

    private final SlackChannelJoinNoticeHandler joinNoticeHandler;
    private final Clock clock;

    public SlackMemberJoinedChannelEventHandler(SlackChannelJoinNoticeHandler joinNoticeHandler) {
        this.joinNoticeHandler = joinNoticeHandler;
        this.clock = Clock.systemUTC();
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return "member_joined_channel";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        String teamId = SlackEventHandler.teamId(root);
        JsonNode event = root.path("event");
        // Staleness only suppresses the time-sensitive ephemeral notice. The bot-self-join registration (a durable
        // consent-surface write) must still apply on a late redelivery, or a retry after a backoff would silently
        // lose the channel's PENDING allow-list row.
        joinNoticeHandler.onMemberJoined(
                SlackEventHandler.receiver(delivery), teamId, event, !isStaleReplay(root), attempt);
    }

    private boolean isStaleReplay(JsonNode root) {
        long eventTimeSeconds = root.path("event_time").asLong(0L);
        if (eventTimeSeconds <= 0) {
            return false;
        }
        long ageSeconds = clock.instant().getEpochSecond() - eventTimeSeconds;
        return ageSeconds > MAX_NOTICE_EVENT_AGE.toSeconds();
    }
}
