package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Durable consumer for monitored Slack channel/group message events. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelMessageHandler implements ProviderEventHandler<JsonNode> {
    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "message");

    /**
     * Message subtypes that still carry user-authored text. {@code file_share} is included because an upload's
     * accompanying comment ("here's the failing trace — is this a race?") is exactly the conversational content the
     * practice review needs; the file itself is dropped by construction (only {@code text} is ever persisted),
     * and a pure upload with no comment is skipped below.
     */
    public static final Set<String> CONTENT_BEARING_SUBTYPES = Set.of("thread_broadcast", "me_message", "file_share");

    private final SlackIngestService ingestService;

    public SlackChannelMessageHandler(SlackIngestService ingestService) {
        this.ingestService = ingestService;
    }

    @Override
    public EventTypeKey key() {
        return KEY;
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    /**
     * Runs the handling with no outer transaction: the ingest asks Slack for the author's name before its own short
     * write, and the deletion and edit paths each run in their own transaction.
     */
    @Override
    public void handle(JsonNode root, EventAttempt attempt) {
        handleEvent(root, attempt);
    }

    private void handleEvent(JsonNode root, EventAttempt attempt) {
        String teamId = AbstractSlackEnvelopeHandler.teamId(root);
        JsonNode event = root.path("event");
        String subtype = event.path("subtype").asString("");
        String channelId = event.path("channel").asString("");

        if ("message_deleted".equals(subtype)) {
            String deletedTs = event.path("deleted_ts")
                    .asString(event.path("previous_message").path("ts").asString(""));
            ingestService.tombstoneMessage(teamId, channelId, deletedTs, attempt);
            return;
        }
        if ("message_changed".equals(subtype)) {
            JsonNode changed = event.path("message");
            if (changed.has("bot_id")) {
                return;
            }
            ingestService.editMessage(
                    teamId,
                    channelId,
                    new SlackIngestService.Edit(
                            changed.path("ts").asString(""),
                            changed.path("thread_ts").asString(null),
                            changed.path("user").asString(""),
                            changed.path("text").asString(""),
                            changed.path("edited").path("ts").asString(null)),
                    attempt);
            return;
        }
        if (event.has("bot_id")) {
            return;
        }
        if (!subtype.isEmpty() && !CONTENT_BEARING_SUBTYPES.contains(subtype)) {
            return;
        }
        if ("file_share".equals(subtype) && event.path("text").asString("").isBlank()) {
            return; // a pure upload with no comment carries no analyzable text
        }
        ingestService.ingestChannelMessage(
                teamId,
                channelId,
                event.path("ts").asString(""),
                event.path("thread_ts").asString(null),
                event.path("user").asString(""),
                event.path("text").asString(""),
                attempt);
    }
}
