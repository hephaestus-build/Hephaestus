package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventAdmission;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackEventResources;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.SlackAnswerDeletions;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.EarlierConnection;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorIngress;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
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
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Decides on each Slack delivery in the transaction that stores it, without a provider call: whether a channel message
 * may be stored, and whether the mentor takes a developer's signed DM.
 *
 * <p>The mentor takes a new message only on a route that it produces; the queue keeps every other one. An edit or a
 * delete goes to both: the queue erases the stored conversation, and the mentor acts only on a message that it holds.
 * So the transport records no producer of its own, and a change of route moves no earlier message.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
class SlackMentorHandoff implements EventAdmission {
    private static final Logger log = LoggerFactory.getLogger(SlackMentorHandoff.class);

    /**
     * The receiver holds the connection here, and a workspace purge holds the workspace before it takes the connection.
     * So intake gives up a lock quickly, and Slack's retry admits the event.
     */
    private static final Duration LOCK_WAIT = Duration.ofMillis(100);

    private static final Pattern ANSWER_KEY = Pattern.compile("slack:v1:[0-9a-f]{40}");

    private static final Answer AS_IT_CAME = new Answer.Later(null);

    private final ObjectMapper mapper;
    private final SlackAnswerDeletions deletions;
    private final MessageTeams slack;
    private final SlackConversationIdentityResolver identities;
    private final MentorIngress mentor;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentGate consent;
    private final boolean conversationIngestEnabled;

    SlackMentorHandoff(
            ObjectMapper mapper,
            SlackAnswerDeletions deletions,
            MessageTeams slack,
            SlackConversationIdentityResolver identities,
            MentorIngress mentor,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentGate consent,
            @Value("${hephaestus.integration.slack.channel-messages.enabled:true}") boolean conversationIngestEnabled) {
        this.mapper = mapper;
        this.deletions = deletions;
        this.slack = slack;
        this.identities = identities;
        this.mentor = mentor;
        this.channels = channels;
        this.consent = consent;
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
    public Answer receive(Event delivery, Receipt receipt) {
        var envelope = mapper.readValue(delivery.content().getBytes(StandardCharsets.UTF_8), JsonNode.class);
        long workspaceId = Objects.requireNonNull(delivery.workspaceId());
        var connected = slack.findActive(workspaceId).orElse(null);
        String team = connected == null ? null : connected.teamId();
        var body = envelope.path("event");
        boolean channel = needsConsent(body);
        boolean deleted = "message_deleted".equals(body.path("subtype").asString(""));
        String bot = connected == null || (channel && !deleted) ? null : connected.botUserId();
        var event = team == null || (channel && !deleted)
                ? null
                : SlackMentorEvent.from(envelope, team, bot).orElse(null);
        // A deletion can arrive while a history read is running. Record it before the inbox acknowledges Slack.
        if (event != null && event.kind() == IngressKind.MESSAGE_DELETED && bot != null && bot.equals(event.author()))
            removedAnswer(workspaceId, event, body.path("previous_message").path("metadata"));
        if (channel) {
            return team == null || !conversationIngestEnabled
                    ? withoutConsent(workspaceId)
                    : channelMessage(workspaceId, team, envelope.path("event"));
        }
        if (connected == null || event == null) return AS_IT_CAME;
        var binding = new Binding(workspaceId, receipt.connectionId(), event.teamId());
        var audience = new Audience(Transport.SLACK, receipt.connectionId(), event.channelId(), event.threadRoot());
        return event.kind() == IngressKind.MESSAGE
                ? message(binding, audience, event, receipt, delivery.receivedAt(), connected.since())
                : change(binding, audience, event, receipt, delivery.receivedAt());
    }

    private void removedAnswer(long workspace, SlackMentorEvent event, JsonNode metadata) {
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
        deletions.removed(workspace, event.teamId(), event.channelId(), identified ? key : null);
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
    private String deletion(String team, String channelId, JsonNode event) {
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
        // Use the byte writer that stores the original form of a reduced deletion, including its JSON escapes.
        return new String(mapper.writeValueAsBytes(kept), StandardCharsets.UTF_8);
    }

    /** @param connectedSince when the connection last became active; null when no record names the time */
    private Answer message(
            Binding binding,
            Audience audience,
            SlackMentorEvent event,
            Receipt receipt,
            Instant receivedAt,
            @Nullable Instant connectedSince) {
        if (mentor.route(binding, audience) != Producer.MENTOR) return AS_IT_CAME;
        // Hephaestus and other apps post in the DM too, and none of them asks the mentor.
        if (event.fromApp()) return new Answer.StoreNothing();
        // A message from before the latest activation belongs to an earlier installation, whatever delivers it now.
        var actor = linkedActor(event, event.author())
                .filter(ignored -> !isForEarlierConnection(binding.workspaceId(), event, connectedSince));
        // A disconnect erases the mentor's rows by the producer, and a person's erasure by the author. Only a captured
        // question keeps its message.
        if (actor.isEmpty()) return new Answer.Handled(Producer.MENTOR.name(), null, null, false);
        boolean captured =
                admit(binding, audience, event, actor.get(), receipt, receivedAt) instanceof Admission.Admitted admitted
                        && admitted.request() != null;
        return new Answer.Handled(
                Producer.MENTOR.name(), source(event), Objects.requireNonNull(event.author()), captured);
    }

    private static boolean isForEarlierConnection(
            long workspaceId, SlackMentorEvent event, @Nullable Instant connectedSince) {
        boolean earlier = connectedSince != null && EarlierConnection.owns(event.sourceTs(), connectedSince);
        if (earlier) EarlierConnection.logNotAnswered(workspaceId);
        return earlier;
    }

    private Answer change(
            Binding binding, Audience audience, SlackMentorEvent event, Receipt receipt, Instant receivedAt) {
        if (!event.fromApp()) {
            linkedActor(event, author(event, receipt))
                    .ifPresent(actor -> admit(binding, audience, event, actor, receipt, receivedAt));
        }
        return AS_IT_CAME;
    }

    /**
     * Slack omits the author of some changes. The mentor's row of the original message names the verified author, and a
     * message that the mentor holds no row for has no author to act for.
     */
    private static @Nullable String author(SlackMentorEvent event, Receipt receipt) {
        if (event.author() != null) return event.author();
        return receipt.earlierAuthor(Producer.MENTOR.name(), source(event)).orElse(null);
    }

    private Optional<VerifiedActor> linkedActor(SlackMentorEvent event, @Nullable String author) {
        if (author == null) return Optional.empty();
        return identities
                .resolveLinkedAccountId(event.teamId(), author)
                .map(account -> new VerifiedActor(author, account));
    }

    private Admission admit(
            Binding binding,
            Audience audience,
            SlackMentorEvent event,
            VerifiedActor actor,
            Receipt receipt,
            Instant receivedAt) {
        return mentor.admit(new IngressEnvelope(
                event.kind(),
                new ProviderEventKey(binding.connectionId(), event.eventId()),
                actor,
                binding,
                audience,
                new MessageRef(event.sourceTs(), event.revision()),
                "provider-event:" + receipt.rowId(),
                event.occurredAt(),
                receivedAt));
    }

    private static String source(SlackMentorEvent event) {
        return SlackEventResources.source(event.channelId(), event.sourceTs());
    }
}
