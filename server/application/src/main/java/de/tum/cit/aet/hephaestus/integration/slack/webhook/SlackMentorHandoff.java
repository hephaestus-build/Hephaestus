package de.tum.cit.aet.hephaestus.integration.slack.webhook;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionAuditRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventIntake;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore.Arrival;
import de.tum.cit.aet.hephaestus.integration.core.handler.ProviderEvent;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.VerifiedWebhookHandoff;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackConversationIdentityResolver;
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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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
    private final ConnectionAuditRepository connectionAudit;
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
        var actor = linkedActor(event)
                .filter(ignored -> connectionAudit
                        .latestActivation(binding.workspaceId(), binding.connectionId())
                        .map(activated -> event.occurredAt().isAfter(activated))
                        .orElse(true));
        // A refused message leaves a receipt without its content, so a retry finds it and admits nothing later.
        var receipt = intake.storeHandled(binding.workspaceId(), forMentor(arrival, actor.isPresent()));
        if (receipt.isEmpty()) return 0;
        actor.ifPresent(verified -> admit(binding, audience, event, verified, receipt.get()));
        return 1;
    }

    private int change(Binding binding, Audience audience, SlackMentorEvent event, Arrival arrival) {
        intake.boundLocks(LOCK_WAIT);
        var receipt = intake.enqueue(binding.workspaceId(), arrival);
        if (receipt.isEmpty()) return 0;
        if (!event.fromApp()) {
            linkedActor(event).ifPresent(actor -> admit(binding, audience, event, actor, receipt.get()));
        }
        return 1;
    }

    private Optional<VerifiedActor> linkedActor(SlackMentorEvent event) {
        String author = event.author();
        if (author == null) return Optional.empty();
        return identities
                .resolveLinkedAccountId(event.teamId(), author)
                .map(account -> new VerifiedActor(author, account));
    }

    private void admit(
            Binding binding,
            Audience audience,
            SlackMentorEvent event,
            VerifiedActor actor,
            ProviderEventIntake.Receipt receipt) {
        mentor.admit(new IngressEnvelope(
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

    /** A disconnect erases the mentor's receipts by this header. */
    private static Arrival forMentor(Arrival arrival, boolean admitted) {
        var headers = new LinkedHashMap<>(arrival.headers());
        headers.put(ProviderEvent.PRODUCER, Producer.MENTOR.name());
        return new Arrival(
                arrival.workspaceId(),
                arrival.provider(),
                arrival.subject(),
                arrival.deliveryKey(),
                headers,
                admitted ? arrival.payload() : "{}".getBytes(StandardCharsets.UTF_8));
    }
}
