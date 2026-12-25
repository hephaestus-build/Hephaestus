package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.EventAttempt;
import de.tum.cit.aet.hephaestus.connections.inbox.EventTypeKey;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventHandler;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackEventHeaders;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
    private final StoredEvents events;
    private final ObjectMapper mapper;

    public SlackConversationDmMessageHandler(
            SlackConversationService conversationService, StoredEvents events, ObjectMapper mapper) {
        this.conversationService = conversationService;
        this.events = events;
        this.mapper = mapper;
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
            case "", "thread_broadcast", "file_share" -> {
                if (event.has("bot_id")) {
                    return;
                }
                List<JsonNode> later = laterEvents();
                if (isDeleted(later)) return;
                String messageTs = event.path("ts").asString("");
                // A message that waited can have edits behind it. The answer is to what the developer last wrote.
                JsonNode latest = newestEdit(later).orElse(event);
                conversationService.handleDm(
                        teamId,
                        channelId,
                        event.path("user").asString(""),
                        new SlackConversationService.DirectMessage(
                                latest.path("text").asString(""),
                                messageTs,
                                event.path("thread_ts").asString(messageTs),
                                "file_share".equals(event.path("subtype").asString(""))
                                        || !event.path("files").isEmpty()),
                        attempt);
            }
            case "message_changed" -> {
                JsonNode message = event.path("message");
                if (!isEditOfAPerson(message)) {
                    return;
                }
                if (events.followsOpenEvent(SlackEventHeaders.SOURCE)) {
                    // Without this the edit finds nothing to change, and the message is stored later with its old text.
                    throw new IllegalStateException("The message that this edit changes is not handled yet");
                }
                List<JsonNode> later = laterEvents();
                // The later edit does this work. Its text must not give way to this one, not even for a moment.
                if (isDeleted(later) || newestEdit(later).isPresent()) return;
                conversationService.replyAfterEdit(
                        teamId,
                        channelId,
                        message.path("user").asString(""),
                        new SlackConversationService.EditedMessage(
                                message.path("text").asString(""),
                                message.path("ts").asString(""),
                                message.path("edited").path("ts").asString("")),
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
                // bot_message, channel notices: nothing Hephaestus answers or keeps.
            }
        }
    }

    /** What happened to the message of this event since then and is not handled yet, oldest first. */
    private List<JsonNode> laterEvents() {
        return events.laterOpenPayloads(SlackEventHeaders.SOURCE).stream()
                .map(payload -> mapper.readTree(payload).path("event"))
                .toList();
    }

    private static boolean isDeleted(List<JsonNode> later) {
        return later.stream()
                .anyMatch(
                        event -> "message_deleted".equals(event.path("subtype").asString("")));
    }

    private static Optional<JsonNode> newestEdit(List<JsonNode> later) {
        return later.stream()
                .map(event -> event.path("message"))
                .filter(SlackConversationDmMessageHandler::isEditOfAPerson)
                .reduce((edit, newer) -> newer);
    }

    /**
     * Slack also sends {@code message_changed} when a reply changes a parent's thread summary; only an edit carries
     * {@code edited}.
     */
    private static boolean isEditOfAPerson(JsonNode message) {
        return message.has("edited") && !message.has("bot_id");
    }
}
