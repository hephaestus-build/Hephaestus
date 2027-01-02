package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Durable consumer for monitored Slack channel/group message events. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackChannelMessageHandler extends ProviderEventHandling<JsonNode> {
    /**
     * Message subtypes that still carry user-authored text. {@code file_share} is included because an upload's
     * accompanying comment ("here's the failing trace — is this a race?") is exactly the conversational content the
     * practice review needs; the file itself is dropped by construction (only {@code text} is ever persisted),
     * and a pure upload with no comment is skipped below.
     */
    public static final Set<String> CONTENT_BEARING_SUBTYPES = Set.of("thread_broadcast", "me_message", "file_share");

    private final SlackIngestService ingestService;

    private final SlackQuestions questions;

    public SlackChannelMessageHandler(SlackIngestService ingestService, SlackQuestions questions) {
        this.questions = questions;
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
        Long workspace = delivery.workspaceId();
        Long connection = delivery.connectionId();
        if (workspace == null || connection == null) return;
        refresh(new Receiver(workspace, connection), root, attempt);
        questions.channel(delivery, root, attempt);
    }

    private void refresh(Receiver receiver, JsonNode root, EventSteps attempt) {
        String teamId = SlackEventHandler.teamId(root);
        JsonNode event = root.path("event");
        String subtype = event.path("subtype").asString("");
        String channelId = event.path("channel").asString("");

        if ("message_deleted".equals(subtype)) {
            JsonNode previous = event.path("previous_message");
            var deleted = new SlackIngestService.Deletion(
                    event.path("deleted_ts").asString(previous.path("ts").asString("")),
                    previous.path("thread_ts").asString(null));
            ingestService.tombstoneMessage(receiver, teamId, channelId, deleted, attempt);
            return;
        }
        if ("message_changed".equals(subtype)) {
            JsonNode changed = event.path("message");
            if (changed.has("bot_id")) {
                return;
            }
            ingestService.editMessage(
                    receiver,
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
        // A pure upload with no comment carries no analyzable text.
        if (event.has("bot_id")
                || (!subtype.isEmpty() && !CONTENT_BEARING_SUBTYPES.contains(subtype))
                || ("file_share".equals(subtype)
                        && event.path("text").asString("").isBlank())) {
            ingestService.refuseReply(
                    receiver,
                    teamId,
                    channelId,
                    event.path("ts").asString(""),
                    event.path("thread_ts").asString(null));
            return;
        }
        ingestService.ingestChannelMessage(
                receiver,
                teamId,
                channelId,
                new SlackIngestService.ChannelMessage(
                        event.path("ts").asString(""),
                        event.path("thread_ts").asString(null),
                        event.path("user").asString(""),
                        event.path("text").asString("")),
                attempt);
    }
}
