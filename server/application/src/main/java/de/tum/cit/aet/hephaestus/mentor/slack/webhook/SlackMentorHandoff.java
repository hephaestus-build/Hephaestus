package de.tum.cit.aet.hephaestus.mentor.slack.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionActivationQuery;
import de.tum.cit.aet.hephaestus.connections.inbox.EventIntake;
import de.tum.cit.aet.hephaestus.connections.inbox.EventIntake.Arrival;
import de.tum.cit.aet.hephaestus.connections.inbox.InboxWriter;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConnections;
import de.tum.cit.aet.hephaestus.connections.provider.slack.webhook.SlackPersonInDelivery;
import de.tum.cit.aet.hephaestus.mentor.slack.conversation.SlackConversationIdentityResolver;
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
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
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
class SlackMentorHandoff implements InboxWriter {
    private static final Logger log = LoggerFactory.getLogger(SlackMentorHandoff.class);

    /**
     * The receiver holds the connection here, and a workspace purge holds the workspace before it takes the connection.
     * So intake gives up a lock quickly, and Slack's retry admits the event.
     */
    private static final Duration LOCK_WAIT = Duration.ofMillis(100);

    private final EventIntake intake;
    private final SlackConnections slack;
    private final ConnectionActivationQuery connections;
    private final SlackConversationIdentityResolver identities;
    private final MentorIngress mentor;
    private final SlackMonitoredChannelRepository channels;
    private final SlackChannelConsentGate consent;
    private final boolean conversationIngestEnabled;
    private final ObjectMapper mapper;

    SlackMentorHandoff(
            EventIntake intake,
            SlackConnections slack,
            ConnectionActivationQuery connections,
            SlackConversationIdentityResolver identities,
            MentorIngress mentor,
            SlackMonitoredChannelRepository channels,
            SlackChannelConsentGate consent,
            @Value("${hephaestus.integration.slack.conversation-ingest.enabled:true}")
                    boolean conversationIngestEnabled,
            ObjectMapper mapper) {
        this.intake = intake;
        this.slack = slack;
        this.connections = connections;
        this.identities = identities;
        this.mentor = mentor;
        this.channels = channels;
        this.consent = consent;
        this.conversationIngestEnabled = conversationIngestEnabled;
        this.mapper = mapper;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int store(long connectionId, Arrival arrival) {
        long workspaceId = Objects.requireNonNull(arrival.workspaceId());
        var envelope = mapper.readTree(arrival.payload());
        String team = slack.findActiveTeamId(workspaceId).orElse(null);
        if (needsConsent(envelope.path("event"))) {
            return team == null || !conversationIngestEnabled
                    ? withoutConsent(workspaceId)
                    : channelMessage(workspaceId, team, envelope.path("event"), arrival);
        }
        var event = team == null
                ? null
                : SlackMentorEvent.from(
                                envelope, team, slack.findBotUserId(workspaceId).orElse(null))
                        .orElse(null);
        if (event == null) return intake.store(arrival);
        var binding = new Binding(workspaceId, connectionId, event.teamId());
        var audience = new Audience(Transport.SLACK, connectionId, event.channelId(), event.threadRoot());
        return event.kind() == IngressKind.MESSAGE
                ? message(binding, audience, event, arrival)
                : change(binding, audience, event, arrival);
    }

    /** Every message that Slack does not mark as one in a DM with the app. */
    private static boolean needsConsent(JsonNode event) {
        return "message".equals(event.path("type").asString(""))
                && !"im".equals(event.path("channel_type").asString(""));
    }

    private int channelMessage(long workspaceId, String team, JsonNode event, Arrival arrival) {
        String channelId = event.path("channel").asString("");
        if ("message_deleted".equals(event.path("subtype").asString(""))) {
            // A channel that is paused keeps its messages, so a deletion applies in each state after the first
            // activation.
            return channels.findConsentAnnouncedAt(workspaceId, channelId).isPresent()
                    ? intake.store(deletion(arrival, team, channelId, event))
                    : withoutConsent(workspaceId);
        }
        // The channel stays shared until this transaction ends. So a pause or a revocation waits for the stored event,
        // which a revocation then erases, and one that committed first keeps the message out of every table.
        intake.boundLocks(LOCK_WAIT);
        return channels.holdForWrite(workspaceId, channelId).isPresent()
                        && consent.ingestAllowed(workspaceId, team, channelId)
                ? intake.store(arrival)
                : withoutConsent(workspaceId);
    }

    private static int withoutConsent(long workspaceId) {
        log.info("Slack channel message not stored: workspaceId={}, reason=no-consent", workspaceId);
        return 0;
    }

    /** Slack quotes the deleted message with its author and words. The event keeps only which message it was. */
    private Arrival deletion(Arrival arrival, String team, String channelId, JsonNode event) {
        var kept = mapper.createObjectNode().put("team_id", team);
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
        return arrival.with(arrival.headers(), mapper.writeValueAsBytes(kept));
    }

    private int message(Binding binding, Audience audience, SlackMentorEvent event, Arrival arrival) {
        if (mentor.route(binding, audience) != Producer.MENTOR) return intake.store(arrival);
        // Hephaestus and other apps post in the DM too, and none of them asks the mentor.
        if (event.fromApp()) return 0;
        intake.boundLocks(LOCK_WAIT);
        // A message from before the latest activation belongs to an earlier installation, whatever delivers it now.
        var actor = linkedActor(event, event.author())
                .filter(ignored -> connections
                        .latestActivation(binding.workspaceId(), binding.connectionId())
                        .map(activated -> event.occurredAt().isAfter(activated))
                        .orElse(true));
        // The receipt holds no content while the admission decides: only a captured question keeps its message.
        var receipt = intake.storeHandled(binding.workspaceId(), forMentor(arrival, event, actor.isPresent()));
        if (receipt.isEmpty()) return 0;
        if (actor.isPresent()
                && admit(binding, audience, event, actor.get(), receipt.get()) instanceof Admission.Admitted admitted
                && admitted.request() != null) {
            intake.keepPayload(binding.workspaceId(), receipt.get(), arrival.payload());
        }
        return 1;
    }

    private int change(Binding binding, Audience audience, SlackMentorEvent event, Arrival arrival) {
        intake.boundLocks(LOCK_WAIT);
        var receipt = intake.enqueue(binding.workspaceId(), arrival);
        if (receipt.isEmpty()) return 0;
        if (!event.fromApp()) {
            linkedActor(event, author(binding, event, arrival))
                    .ifPresent(actor -> admit(binding, audience, event, actor, receipt.get()));
        }
        return 1;
    }

    /**
     * Slack omits the author of some changes. The mentor's receipt of the original message names the verified author,
     * and a message that the mentor holds no receipt for has no author to act for.
     */
    private @Nullable String author(Binding binding, SlackMentorEvent event, Arrival arrival) {
        if (event.author() != null) return event.author();
        return intake.handledHeader(
                        binding.workspaceId(),
                        arrival.provider(),
                        Map.of(
                                ProviderEvent.PRODUCER,
                                Producer.MENTOR.name(),
                                SlackPersonInDelivery.SOURCE,
                                source(event)),
                        SlackPersonInDelivery.SOURCE_AUTHOR)
                .orElse(null);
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
            EventIntake.Receipt receipt) {
        return mentor.admit(new IngressEnvelope(
                event.kind(),
                new ProviderEventKey(binding.connectionId(), event.eventId()),
                actor,
                binding,
                audience,
                new MessageRef(event.sourceTs(), event.revision()),
                "provider-event:" + receipt.id(),
                event.occurredAt(),
                receipt.receivedAt()));
    }

    private static String source(SlackMentorEvent event) {
        return event.channelId() + "/" + event.sourceTs();
    }

    /**
     * The receipt of a question holds no content yet. A disconnect erases the mentor's receipts by the producer, and a
     * person's erasure by the author.
     */
    private static Arrival forMentor(Arrival arrival, SlackMentorEvent event, boolean linked) {
        var headers = new LinkedHashMap<>(arrival.headers());
        headers.put(ProviderEvent.PRODUCER, Producer.MENTOR.name());
        if (linked) {
            headers.put(SlackPersonInDelivery.SOURCE, source(event));
            headers.put(SlackPersonInDelivery.SOURCE_AUTHOR, Objects.requireNonNull(event.author()));
        }
        return arrival.with(headers, "{}".getBytes(StandardCharsets.UTF_8));
    }
}
