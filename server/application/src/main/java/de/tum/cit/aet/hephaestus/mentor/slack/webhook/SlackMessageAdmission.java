package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.inbox.EventArrival;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventAdmission;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Applies channel consent and records deletions of the app's answers before acknowledgment. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackMessageAdmission implements ProviderEventAdmission<JsonNode> {
    private static final Logger log = LoggerFactory.getLogger(SlackMessageAdmission.class);

    /**
     * The receiver holds the connection here, and a workspace purge holds the workspace before it takes the connection.
     * So intake gives up a lock quickly, and Slack's retry admits the event.
     */
    private static final Duration LOCK_WAIT = Duration.ofMillis(100);

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9]{1,64}");
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{10}\\.[0-9]{6}");
    private static final Pattern ANSWER_KEY = Pattern.compile("slack:v1:[0-9a-f]{40}");

    private static final Answer AS_IT_CAME = new Answer.Later(null);

    private final SlackAnswerDeletions deletions;
    private final MessageTeams slack;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentGate consent;
    private final boolean conversationIngestEnabled;

    SlackMessageAdmission(
            SlackAnswerDeletions deletions,
            MessageTeams slack,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentGate consent,
            @Value("${hephaestus.integration.slack.channel-messages.enabled:true}") boolean conversationIngestEnabled) {
        this.deletions = deletions;
        this.slack = slack;
        this.channels = channels;
        this.consent = consent;
        this.conversationIngestEnabled = conversationIngestEnabled;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    public Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    public Duration lockWait() {
        return LOCK_WAIT;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Answer receive(JsonNode envelope, EventArrival arrival) {
        long workspaceId = arrival.workspaceId();
        var connected = slack.findActive(workspaceId).orElse(null);
        String team = connected == null ? null : connected.teamId();
        var body = envelope.path("event");
        // A deletion can arrive while a history read is running. Record it before the inbox acknowledges Slack.
        if (connected != null
                && connected.botUserId() != null
                && deletesOwnAnswer(envelope, connected.teamId(), connected.botUserId())) {
            removedAnswer(
                    workspaceId,
                    connected.teamId(),
                    body.path("channel").asString(""),
                    body.path("previous_message").path("metadata"));
        }
        if (needsConsent(body)) {
            return team == null || !conversationIngestEnabled
                    ? withoutConsent(workspaceId)
                    : channelMessage(workspaceId, team, body);
        }
        return AS_IT_CAME;
    }

    private static boolean deletesOwnAnswer(JsonNode envelope, String team, String bot) {
        var event = envelope.path("event");
        var previous = event.path("previous_message");
        String deliveredTeam = envelope.has("team_id")
                ? envelope.path("team_id").asString("")
                : envelope.path("authorizations").path(0).path("team_id").asString("");
        String channel = event.path("channel").asString("");
        String channelType = text(event, "channel_type");
        String deletedAt = event.path("deleted_ts").asString("");
        String revision = event.path("event_ts").asString("");
        String thread = previous.path("thread_ts").asString(null);
        return "event_callback".equals(envelope.path("type").asString(""))
                && ID.matcher(envelope.path("event_id").asString("")).matches()
                && team.equals(deliveredTeam)
                && "message".equals(event.path("type").asString(""))
                && "message_deleted".equals(event.path("subtype").asString(""))
                && channel.startsWith("D")
                && ID.matcher(channel).matches()
                && (channelType == null || "im".equals(channelType))
                && (!previous.has("channel")
                        || channel.equals(previous.path("channel").asString("")))
                && bot.equals(text(previous, "user"))
                && TIMESTAMP.matcher(deletedAt).matches()
                && (!previous.has("ts") || deletedAt.equals(previous.path("ts").asString("")))
                && (!previous.has("thread_ts")
                        || (thread != null && TIMESTAMP.matcher(thread).matches() && thread.compareTo(deletedAt) <= 0))
                && TIMESTAMP.matcher(revision).matches()
                && revision.compareTo(deletedAt) >= 0;
    }

    private static @Nullable String text(JsonNode object, String field) {
        var value = object.path(field);
        return value.isString() ? value.asString() : null;
    }

    private void removedAnswer(long workspace, String team, String channel, JsonNode metadata) {
        var payload = metadata.path("event_payload");
        String key = payload.path("key").asString("");
        // Slack does not guarantee metadata on previous_message. Only a known key narrows the deletion.
        boolean identified =
                DeliveryKeys.SLACK_EVENT_TYPE.equals(metadata.path("event_type").asString(""))
                        && DeliveryKeys.SlackKind.ANSWER
                                .value()
                                .equals(payload.path("kind").asString(""))
                        && payload.path("v").asInt(0) == 1
                        && ANSWER_KEY.matcher(key).matches();
        deletions.removed(workspace, team, channel, identified ? key : null);
    }

    /** Every message that Slack does not mark as one in a DM with the app. */
    private static boolean needsConsent(JsonNode event) {
        return "message".equals(event.path("type").asString(""))
                && !"im".equals(event.path("channel_type").asString(""));
    }

    private Answer channelMessage(long workspaceId, String team, JsonNode event) {
        String channelId = event.path("channel").asString("");
        if ("message_deleted".equals(event.path("subtype").asString(""))) {
            // A channel that is paused keeps its messages, so a deletion applies in each state after the first
            // activation.
            return channels.findConsentAnnouncedAt(workspaceId, channelId).isPresent()
                    ? new Answer.Later(deletion(team, channelId, event))
                    : withoutConsent(workspaceId);
        }
        // The channel stays shared until this transaction ends. So a pause or a revocation waits for the stored event,
        // which a revocation then erases, and one that committed first keeps the message out of every table.
        return channels.holdForWrite(workspaceId, channelId).isPresent()
                        && consent.ingestAllowed(workspaceId, team, channelId)
                ? AS_IT_CAME
                : withoutConsent(workspaceId);
    }

    private static Answer withoutConsent(long workspaceId) {
        log.info("Slack channel message not stored: workspaceId={}, reason=no-consent", workspaceId);
        return new Answer.StoreNothing();
    }

    /** Slack quotes the deleted message with its author and words. The event keeps only which message it was. */
    private static JsonNode deletion(String team, String channelId, JsonNode event) {
        var kept = JsonNodeFactory.instance.objectNode().put("team_id", team);
        kept.putObject("event")
                .put("type", "message")
                .put("subtype", "message_deleted")
                .put("channel", channelId)
                .put(
                        "deleted_ts",
                        event.path("deleted_ts")
                                .asString(event.path("previous_message")
                                        .path("ts")
                                        .asString("")));
        return kept;
    }
}
