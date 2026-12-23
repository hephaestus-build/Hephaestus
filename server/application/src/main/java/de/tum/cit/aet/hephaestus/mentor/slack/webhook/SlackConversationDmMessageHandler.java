package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Routes the developer's DMs with the app from the unified Slack provider inbox: new messages (top level or in a
 * thread), edits and deletions. Messages of bots, the app's own included, are never routed.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConversationDmMessageHandler implements ProviderEventHandler<JsonNode> {

    private static final EventTypeKey KEY = new EventTypeKey(IntegrationKind.SLACK, "message_im");

    private final SlackConversationService conversationService;

    public SlackConversationDmMessageHandler(SlackConversationService conversationService) {
        this.conversationService = conversationService;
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
        JsonNode event = root.path("event");
        if (!"message".equals(event.path("type").asString(""))
                || !"im".equals(event.path("channel_type").asString(""))) {
            return;
        }
        String teamId = SlackEventHandler.teamId(root);
        String channelId = event.path("channel").asString("");
        switch (event.path("subtype").asString("")) {
            case "", "thread_broadcast" -> {
                if (event.has("bot_id")) {
                    return;
                }
                String messageTs = event.path("ts").asString("");
                conversationService.handleDm(
                        teamId,
                        channelId,
                        event.path("user").asString(""),
                        new SlackConversationService.DirectMessage(
                                event.path("text").asString(""),
                                messageTs,
                                event.path("thread_ts").asString(messageTs)),
                        attempt);
            }
            case "message_changed" -> {
                JsonNode message = event.path("message");
                // Slack also sends message_changed when a reply changes a parent's thread summary; only an edit
                // carries "edited".
                if (message.has("bot_id") || !message.has("edited")) {
                    return;
                }
                conversationService.supportAfterEdit(
                        teamId,
                        channelId,
                        message.path("user").asString(""),
                        message.path("edited").path("ts").asString(""),
                        message.path("text").asString(""),
                        attempt);
                conversationService.handleEdit(
                        teamId,
                        channelId,
                        message.path("user").asString(""),
                        message.path("ts").asString(""),
                        message.path("text").asString(""),
                        attempt);
            }
            case "message_deleted" -> {
                JsonNode previous = event.path("previous_message");
                String deletedTs =
                        event.path("deleted_ts").asString(previous.path("ts").asString(""));
                if (previous.has("bot_id")
                        || (previous.has("ts")
                                && !deletedTs.equals(previous.path("ts").asString("")))
                        || (previous.has("channel")
                                && !channelId.equals(previous.path("channel").asString("")))) {
                    return;
                }
                conversationService.handleDelete(
                        teamId, channelId, previous.path("user").asString(""), deletedTs, attempt);
            }
            default -> {
                // bot_message, file_share, channel notices: nothing Hephaestus answers or keeps.
            }
        }
    }
}
