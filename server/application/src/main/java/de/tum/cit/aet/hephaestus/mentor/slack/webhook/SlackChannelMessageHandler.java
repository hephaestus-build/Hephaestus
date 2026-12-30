package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.mentor.handler.events.MentorEventHandling;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.MentorSlack;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Durable consumer for monitored Slack channel/group message events. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelMessageHandler extends MentorEventHandling<JsonNode> {
    private @Nullable MentorSlack mentor;

    @Autowired(required = false)
    void mentor(MentorSlack runtime) {
        this.mentor = runtime;
    }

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
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return "message";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    /**
     * Runs the handling with no outer transaction: the ingest asks Slack for the author's name before its own short
     * write, and the deletion and edit paths each run in their own transaction.
     */
    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        String teamId = SlackEventHandler.teamId(root);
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
                new SlackIngestService.ChannelMessage(
                        event.path("ts").asString(""),
                        event.path("thread_ts").asString(null),
                        event.path("user").asString(""),
                        event.path("text").asString("")),
                attempt);
        if (mentor != null && !attempt.isTooLateToRespond()) {
            mentor.mention(
                    teamId,
                    channelId,
                    event.path("user").asString(""),
                    event.path("ts").asString(""),
                    event.path("thread_ts").asString(""),
                    event.path("text").asString(""));
        }
    }
}
