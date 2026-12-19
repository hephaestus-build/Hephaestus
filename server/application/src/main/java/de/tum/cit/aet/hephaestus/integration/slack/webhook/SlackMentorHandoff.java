package de.tum.cit.aet.hephaestus.integration.slack.webhook;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventIntake;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore.Arrival;
import de.tum.cit.aet.hephaestus.integration.core.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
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
import de.tum.cit.aet.hephaestus.work.integration.core.spi.VerifiedWebhookHandoff;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Hands a developer's signed DM to the mentor in the transaction that receives it, without a provider call.
 *
 * <p>The mentor takes a new message only on a route that it produces; the queue keeps every other one. An edit or a
 * delete goes to both: the queue erases the stored conversation, and the mentor acts only on a message that it holds.
 * So the transport records no producer of its own, and a change of route moves no earlier message.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackMentorHandoff implements VerifiedWebhookHandoff {
    /**
     * The receiver holds the connection here, and a workspace purge holds the workspace before it takes the connection.
     * So intake gives up a lock quickly, and Slack's retry admits the event.
     */
    private static final Duration LOCK_WAIT = Duration.ofMillis(100);

    private final ProviderEventStore queue;
    private final ProviderEventIntake intake;
    private final ConnectionMetadataQuery connections;
    private final SlackConversationIdentityResolver identities;
    private final MentorIngress mentor;
    private final ObjectMapper mapper;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.SLACK;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int store(LockedBinding connection, Arrival arrival) {
        var event = connection.config() instanceof ConnectionConfig.SlackConfig config
                ? SlackMentorEvent.from(mapper.readTree(arrival.payload()), config)
                        .orElse(null)
                : null;
        if (event == null) return queue.store(List.of(arrival));
        var binding = new Binding(Objects.requireNonNull(arrival.workspaceId()), connection.id(), event.teamId());
        var audience = new Audience(Transport.SLACK, connection.id(), event.channelId(), event.threadRoot());
        return event.kind() == IngressKind.MESSAGE
                ? message(binding, audience, event, arrival)
                : change(binding, audience, event, arrival);
    }

    private int message(Binding binding, Audience audience, SlackMentorEvent event, Arrival arrival) {
        if (mentor.route(binding, audience) != Producer.MENTOR) return queue.store(List.of(arrival));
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
                                ProviderEvent.SLACK_SOURCE,
                                source(event)),
                        ProviderEvent.SLACK_SOURCE_AUTHOR)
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
            ProviderEventIntake.Receipt receipt) {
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
            headers.put(ProviderEvent.SLACK_SOURCE, source(event));
            headers.put(ProviderEvent.SLACK_SOURCE_AUTHOR, Objects.requireNonNull(event.author()));
        }
        return new Arrival(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                arrival.deliveryKey(),
                headers,
                "{}".getBytes(StandardCharsets.UTF_8));
    }
}
