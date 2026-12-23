package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelJoinNoticeHandler;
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
public class SlackMemberJoinedChannelEventHandler implements ProviderEventHandler<JsonNode> {

    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "member_joined_channel");

    private static final Duration MAX_NOTICE_EVENT_AGE = Duration.ofMinutes(10);

    private final SlackChannelJoinNoticeHandler joinNoticeHandler;
    private final Clock clock;

    public SlackMemberJoinedChannelEventHandler(SlackChannelJoinNoticeHandler joinNoticeHandler) {
        this.joinNoticeHandler = joinNoticeHandler;
        this.clock = Clock.systemUTC();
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
        String teamId = SlackEventHandler.teamId(root);
        JsonNode event = root.path("event");
        // Staleness only suppresses the time-sensitive ephemeral notice. The bot-self-join registration (a durable
        // consent-surface write) must still apply on a late redelivery, or a poison-backoff replay would silently
        // lose the channel's PENDING allow-list row.
        joinNoticeHandler.onMemberJoined(teamId, event, !isStaleReplay(root), attempt);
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
