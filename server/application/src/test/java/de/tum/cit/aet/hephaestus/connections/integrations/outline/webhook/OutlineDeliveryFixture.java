package de.tum.cit.aet.hephaestus.connections.integrations.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.client.OutlineClientFixture;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.testconfig.TestEventAttempt;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

public record OutlineDeliveryFixture(OutlineDeliveryProof proof, long workspaceId, Outline access) {
    public OutlineDeliveryFixture(OutlineConnectionResolver resolver, long workspaceId) {
        this(
                new OutlineDeliveryProof(resolver, JsonMapper.shared()),
                workspaceId,
                OutlineClientFixture.sources(resolver));
    }

    public static ProviderEvent.Details subscription(String route, List<String> about) {
        return new ProviderEvent.Details(null, new ProviderEvent.Subscription(route), about, Map.of(), null);
    }

    public static ProviderEvent stored(String subject, byte[] payload, Instant at) {
        return new ProviderEvent(subject, subscription("key/route", List.of()), payload, at);
    }

    public static ProviderEventStore.Claimed claimed(
            long id, long workspaceId, String subject, byte[] payload, Instant at) {
        return new ProviderEventStore.Claimed(id, workspaceId, stored(subject, payload, at), 1, 0, 1, null);
    }

    public Event.@Nullable Connection prove(ProviderEvent event) {
        return proof.prove(workspaceId, event);
    }

    public EventHandler.Answer handle(EventHandler handler, String subject, byte[] payload, String route) {
        var event = new ProviderEvent(subject, subscription(route, List.of()), payload, Instant.now());
        var connection = prove(event);
        if (connection == null) return new EventHandler.Answer.Skipped();
        TestEventAttempt.configure(handler, new PassThroughTransactionTemplate());
        return handler.handle(
                new Event(
                        handler.tool(),
                        handler.eventName(),
                        workspaceId,
                        event.receivedAt(),
                        event.contentAsText(),
                        connection,
                        event.details().connectionId()),
                EventSteps.untracked());
    }
}
