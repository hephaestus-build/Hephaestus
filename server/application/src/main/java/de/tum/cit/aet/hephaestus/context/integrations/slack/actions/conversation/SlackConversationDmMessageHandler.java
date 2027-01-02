package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.conversation;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackQuestions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Routes the developer's DMs with the app from the unified Slack provider inbox: new messages (top level or in a
 * thread), edits and deletions. Messages of bots, the app's own included, are never routed.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackConversationDmMessageHandler extends ProviderEventHandling<JsonNode> {

    private final SlackConversationService conversationService;
    private final StoredEvents events;
    private final ObjectMapper mapper;
    private final SlackQuestions questions;

    public SlackConversationDmMessageHandler(
            SlackConversationService conversationService,
            StoredEvents events,
            ObjectMapper mapper,
            SlackQuestions questions) {
        this.conversationService = conversationService;
        this.events = events;
        this.mapper = mapper;
        this.questions = questions;
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public String eventName() {
        return "message_im";
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        JsonNode event = root.path("event");
        if (!"message".equals(event.path("type").asString(""))
                || !"im".equals(event.path("channel_type").asString(""))) {
            return;
        }
        Long workspace = delivery.workspaceId();
        Long connection = delivery.connectionId();
        if (workspace == null || connection == null) return;
        var receiver = new Receiver(workspace, connection);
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
                var newer = newestEdit(later);
                JsonNode latest = newer.orElse(event);
                if (!conversationService.handleDm(
                        receiver,
                        teamId,
                        channelId,
                        event.path("user").asString(""),
                        new SlackConversationService.DirectMessage(
                                latest.path("text").asString(""),
                                messageTs,
                                event.path("thread_ts").asString(messageTs),
                                SlackMessageEvents.hasFile(latest)),
                        attempt)) return;
                if (newer.isPresent()) {
                    if (!(event instanceof ObjectNode original)) return;
                    var updated = original.deepCopy();
                    updated.put("text", latest.path("text").asString(""));
                    updated.put("has_files", SlackMessageEvents.hasFile(latest));
                    questions.direct(delivery, teamId, updated, attempt);
                } else questions.direct(delivery, teamId, event, attempt);
            }
            case "message_changed" -> {
                JsonNode message = event.path("message");
                if (!isEditOfAPerson(message)) {
                    return;
                }
                if (events.followsOpenEvent()) {
                    // Without this the edit finds nothing to change, and the message is stored later with its old text.
                    throw new IllegalStateException("The message that this edit changes is not handled yet");
                }
                List<JsonNode> later = laterEvents();
                // The later edit does this work. Its text must not give way to this one, not even for a moment.
                if (isDeleted(later) || newestEdit(later).isPresent()) return;
                var edit = conversationService.replyAfterEdit(
                        receiver,
                        teamId,
                        channelId,
                        message.path("user").asString(""),
                        new SlackConversationService.EditedMessage(
                                message.path("text").asString(""),
                                message.path("ts").asString(""),
                                message.path("edited").path("ts").asString("")),
                        attempt);
                if (edit == SlackConversationService.Edit.REVISE) questions.direct(delivery, teamId, event, attempt);
                if (edit == SlackConversationService.Edit.FORGET)
                    questions.forgetEdit(
                            workspace, teamId, channelId, message.path("ts").asString(""));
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
                if (!conversationService.handleDelete(
                        receiver, teamId, channelId, previous.path("user").asString(""), deletedTs, attempt)) return;
                if (!event.has("deleted_ts") && event instanceof ObjectNode object)
                    event = object.deepCopy().put("deleted_ts", deletedTs);
                questions.direct(delivery, teamId, event, attempt);
            }
            default -> {
                // bot_message, channel notices: nothing Hephaestus answers or keeps.
            }
        }
    }

    /** What happened to the message of this event since then and is not handled yet, oldest first. */
    private List<JsonNode> laterEvents() {
        return events.laterOpenPayloads().stream()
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
