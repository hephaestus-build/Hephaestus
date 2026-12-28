package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventDispatch;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderEventHandling;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineChanges;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletion;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineEventType;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The signed body names the subscription. Its active connection must still use the route the receiver verified. */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
public class OutlineWebhookEventHandler extends ProviderEventHandling<JsonNode> {

    private final OutlineConnectionResolver connections;
    private final OutlineChanges changes;

    @Override
    public String tool() {
        return "outline";
    }

    @Override
    public String eventName() {
        return OutlineEventType.KEY.eventType();
    }

    @Override
    protected Class<JsonNode> payloadType() {
        return JsonNode.class;
    }

    @Override
    protected void handlePayload(Event delivery, JsonNode root, EventSteps attempt) {
        String route = ProviderEventDispatch.subscriptionRoute();
        if (route == null) return;
        String id = root.path("webhookSubscriptionId").asString("");
        var deletion = OutlineDeletion.in(root).orElse(null);
        if (deletion != null) {
            connections.forDeletion(id, route).ifPresent(source -> changes.delete(source, deletion, attempt));
            return;
        }
        connections.forDelivery(id, route).ifPresent(grant -> {
            changes.refresh(grant, root, attempt);
            // On a change during the refresh, retry with the current key or drop the event if the connection ended.
            connections.requireCurrent(grant);
        });
    }
}
