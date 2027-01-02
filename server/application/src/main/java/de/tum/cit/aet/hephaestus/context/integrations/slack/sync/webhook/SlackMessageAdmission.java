package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import static de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents.ID;
import static de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents.text;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/** Applies the choice of the author and the consent of the channel. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class SlackMessageAdmission implements EventAdmission {
    private static final Logger log = LoggerFactory.getLogger(SlackMessageAdmission.class);

    /**
     * The receiver holds the connection here, and a workspace purge holds the workspace before it takes the connection.
     * So intake gives up a lock quickly, and Slack's retry admits the event.
     */
    private static final Duration LOCK_WAIT = Duration.ofMillis(100);

    private static final Answer AS_IT_CAME = new Answer.Later(null);

    private final ObjectMapper mapper;
    private final SlackChannelMembers membership;
    private final MessageTeams slack;
    private final SlackMonitoredChannelRepository channels;
    private final SlackMessageRepository messages;
    private final SlackThreadRepository threads;
    private final SlackChannelConsentGate consent;
    private final SlackParticipantConsentGate participants;
    private final boolean conversationIngestEnabled;

    SlackMessageAdmission(
            ObjectMapper mapper,
            SlackChannelMembers membership,
            MessageTeams slack,
            SlackMonitoredChannelRepository channels,
            SlackMessageRepository messages,
            SlackThreadRepository threads,
            SlackChannelConsentGate consent,
            SlackParticipantConsentGate participants,
            @Value("${hephaestus.integration.slack.channel-messages.enabled:true}") boolean conversationIngestEnabled) {
        this.mapper = mapper;
        this.membership = membership;
        this.slack = slack;
        this.channels = channels;
        this.messages = messages;
        this.threads = threads;
        this.consent = consent;
        this.participants = participants;
        this.conversationIngestEnabled = conversationIngestEnabled;
    }

    @Override
    public String tool() {
        return "slack";
    }

    @Override
    public @Nullable String onlyEvent() {
        return null;
    }

    @Override
    public Duration lockWait() {
        return LOCK_WAIT;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer receive(Event delivery) {
        var envelope = mapper.readValue(delivery.content(), JsonNode.class);
        long workspaceId = Objects.requireNonNull(delivery.workspaceId());
        var connected = slack.findActive(workspaceId).orElse(null);
        if (connected != null
                && !Objects.equals(
                        delivery.connectionId(), connected.connection().connectionId()))
            return new Answer.StoreNothing();
        String team = connected == null ? null : connected.teamId();
        var body = envelope.path("event");
        String type = body.path("type").asString("");
        if ("user_change".equals(type)) {
            var user = body.path("user");
            var id = text(user, "id");
            if (connected != null
                    && team != null
                    && team.equals(text(envelope, "team_id"))
                    && id != null
                    && ID.matcher(id).matches()) {
                boolean incomplete = !user.path("deleted").isBoolean()
                        || !user.path("is_restricted").isBoolean()
                        || !user.path("is_ultra_restricted").isBoolean();
                membership.invalidateMember(
                        workspaceId,
                        connected.connection().connectionId(),
                        team,
                        id,
                        incomplete || user.path("deleted").asBoolean(true),
                        user.path("is_restricted").asBoolean(true)
                                || user.path("is_ultra_restricted").asBoolean(true));
            }
            return new Answer.StoreNothing();
        }
        if (type.startsWith("reaction_") || type.startsWith("file_")) {
            if (team != null && team.equals(text(envelope, "team_id"))) {
                if (type.startsWith("reaction_")) {
                    var item = body.path("item");
                    var channel = text(item, "channel");
                    var ts = text(item, "ts");
                    if (channel != null
                            && ID.matcher(channel).matches()
                            && ts != null
                            && SlackMessageEvents.validTimestamp(ts)) {
                        channels.invalidateDetails(workspaceId, team, channel);
                        messages.clearDetails(workspaceId, team, channel, ts);
                    }
                } else {
                    var file = text(body, "file_id");
                    if (file != null && ID.matcher(file).matches()) {
                        channels.invalidateDetails(workspaceId, team, null);
                        messages.clearFile(workspaceId, team, file);
                    }
                }
            }
            return new Answer.StoreNothing();
        }
        if ("message".equals(type)) {
            String deliveredTeam = envelope.has("team_id")
                    ? text(envelope, "team_id")
                    : text(envelope.path("authorizations").path(0), "team_id");
            if (connected != null && !connected.teamId().equals(deliveredTeam)) return new Answer.StoreNothing();
            String bot = connected == null ? null : connected.botUserId();
            if (SlackChannelEvents.isChannelMessage(body))
                return team == null || !conversationIngestEnabled
                        ? withoutConsent(workspaceId)
                        : channelMessage(workspaceId, team, bot, body);
            // Deletions must still erase the question after access to the team ends.
            if (!"message_deleted".equals(text(body, "subtype"))
                    && (bot == null
                            || bot.isBlank()
                            || SlackMessageEvents.observations(new SlackMessageEvents.Direct(body, bot))
                                    .isEmpty())) return new Answer.StoreNothing();
        }
        return AS_IT_CAME;
    }

    private Answer channelMessage(long workspaceId, String team, @Nullable String bot, JsonNode event) {
        String channelId = event.path("channel").asString("");
        if (!ID.matcher(channelId).matches()) return new Answer.StoreNothing();
        if ("message_deleted".equals(event.path("subtype").asString(""))) {
            var previous = event.path("previous_message");
            String deleted = event.has("deleted_ts") ? text(event, "deleted_ts") : text(previous, "ts");
            if (deleted == null
                    || !SlackMessageEvents.validTimestamp(deleted)
                    || (previous.has("ts") && !deleted.equals(text(previous, "ts")))) return new Answer.StoreNothing();
            // A channel that is paused keeps its messages, so a deletion applies in each state after the first
            // activation.
            return channels.findConsentAnnouncedAt(workspaceId, team, channelId).isPresent()
                    ? new Answer.Later(deletion(team, channelId, deleted, text(previous, "thread_ts")))
                    : withoutConsent(workspaceId);
        }
        var source = SlackChannelEvents.message(event);
        String ts = text(source, "ts");
        String root = text(source, "thread_ts");
        String subtype = source.path("subtype").asString("");
        if (!SlackMessageEvents.validMessage(event)) return new Answer.StoreNothing();
        boolean reply = root != null && !root.equals(ts) && !SlackChannelEvents.isEdit(event);
        var answer = (bot != null && bot.equals(text(source, "user")))
                        || (!subtype.isEmpty()
                                && !SlackChannelMessageHandler.CONTENT_BEARING_SUBTYPES.contains(subtype))
                ? new Answer.StoreNothing()
                : admitted(workspaceId, team, channelId, event);
        // The thread keeps only that Slack has a reply which is not here.
        if (reply && answer instanceof Answer.StoreNothing)
            threads.markUnstoredReply(workspaceId, team, channelId, Objects.requireNonNull(root));
        return answer;
    }

    private Answer admitted(long workspaceId, String team, String channelId, JsonNode event) {
        // The person comes before the channel, as in the storage of the message. The decision stays held until this
        // transaction ends, so an opt-out waits for the stored event and then ends it.
        if (!authorAllows(workspaceId, team, event)) return withoutConsent(workspaceId);
        // The channel stays shared until this transaction ends. So a pause or a revocation waits for the stored event,
        // which a revocation then erases, and one that committed first keeps the message out of every table.
        return channels.holdForWrite(workspaceId, channelId).isPresent()
                        && consent.ingestAllowed(workspaceId, team, channelId)
                ? new Answer.Later(message(team, event))
                : withoutConsent(workspaceId);
    }

    /** Only a message that Slack marks as one of an app can come without a person. */
    private boolean authorAllows(long workspaceId, String team, JsonNode event) {
        var message = SlackChannelEvents.message(event);
        String author = SlackChannelEvents.author(event);
        if (author.isBlank()) return message.has("bot_id");
        return SlackChannelEvents.isEdit(event)
                ? participants.admitEdit(workspaceId, team, author)
                : participants.admitIngestionWrite(
                        workspaceId, team, author, message.path("ts").asString(""));
    }

    private static Answer withoutConsent(long workspaceId) {
        log.info("Slack channel message not stored: workspaceId={}, reason=no-consent", workspaceId);
        return new Answer.StoreNothing();
    }

    /**
     * The fields that {@link SlackChannelMessageHandler} reads, and the kind of the channel. Slack also sends the first
     * message of a thread, the words before an edit and shared messages, which can be the words of other people.
     */
    private String message(String team, JsonNode event) {
        var kept = JsonNodeFactory.instance.objectNode().put("team_id", team);
        var message = kept.putObject("event");
        copy(event, message, "type", "subtype", "channel", "channel_type");
        var source = SlackChannelEvents.message(event);
        if (SlackChannelEvents.isEdit(event)) {
            message = message.putObject("message");
            copy(source.path("edited"), message.putObject("edited"), "ts");
        }
        copy(source, message, "ts", "thread_ts", "user", "bot_id");
        // The handler reads no words of an app, and they can repeat the words of a person.
        if (!source.has("bot_id")) copy(source, message, "text");
        return json(kept);
    }

    private static void copy(JsonNode from, ObjectNode to, String... fields) {
        for (String field : fields) {
            var value = from.path(field);
            if (value.isValueNode()) to.set(field, value);
        }
    }

    /**
     * Slack quotes the deleted message with its author and words. The event keeps only which message it was, and of which
     * thread: the stored thread can be gone.
     */
    private String deletion(String team, String channelId, String deleted, @Nullable String root) {
        var kept = JsonNodeFactory.instance.objectNode().put("team_id", team);
        var event = kept.putObject("event")
                .put("type", "message")
                .put("subtype", "message_deleted")
                .put("channel", channelId)
                .put("deleted_ts", deleted);
        if (root != null && SlackMessageEvents.validTimestamp(root) && root.compareTo(deleted) <= 0)
            event.putObject("previous_message").put("thread_ts", root);
        return json(kept);
    }

    /** Uses the byte writer, so that the stored form keeps its JSON escapes. */
    private String json(JsonNode kept) {
        return new String(mapper.writeValueAsBytes(kept), StandardCharsets.UTF_8);
    }
}
