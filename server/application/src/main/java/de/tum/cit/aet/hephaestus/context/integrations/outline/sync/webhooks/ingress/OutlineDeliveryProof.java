package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.webhooks.ingress;

import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConnectionResolver;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Delivery;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline.Removal;
import de.tum.cit.aet.hephaestus.context.sync.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventProof;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
public class OutlineDeliveryProof implements ProviderEventProof {
    private final OutlineConnectionResolver connections;
    private final ObjectMapper mapper;

    private record Reference(Delivery delivery) implements Event.Connection {
        @Override
        public String toString() {
            return "Outline delivery reference";
        }
    }

    @Override
    public boolean owns(String subject) {
        return subject.startsWith(OutlineSubjectKeyDeriver.SUBJECT_PREFIX);
    }

    @Override
    public Event.@Nullable Connection prove(@Nullable Long workspaceId, ProviderEvent event) {
        if (!(event.details().sender() instanceof ProviderEvent.Subscription sender)) return null;
        final JsonNode root;
        try {
            root = mapper.readTree(event.contentAsText());
        } catch (JacksonException failure) {
            throw new PayloadParsingException("Outline webhook payload cannot be parsed", failure);
        }
        if (!root.isObject()) throw new PayloadParsingException("Outline webhook payload cannot be parsed");
        String id = root.path("webhookSubscriptionId").asString("");
        var deletion = OutlineDeletion.in(root).orElse(null);
        if (deletion != null) {
            return connections
                    .forDeletion(id, sender.route())
                    .filter(source -> Objects.equals(workspaceId, source.workspaceId()))
                    .map(source -> new Reference(new Removal(source, deletion.type(), deletion.id(), deletion.at())))
                    .orElse(null);
        }
        return connections
                .forDelivery(id, sender.route())
                .filter(grant -> Objects.equals(workspaceId, grant.workspaceId()))
                .map(grant -> new Reference(grant))
                .orElse(null);
    }

    public static Delivery resolve(Event.Connection connection) {
        if (connection instanceof Reference reference) return reference.delivery();
        throw new IllegalArgumentException("Expected a proved delivery");
    }
}
