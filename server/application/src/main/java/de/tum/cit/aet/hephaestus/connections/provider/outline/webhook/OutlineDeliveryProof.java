package de.tum.cit.aet.hephaestus.connections.provider.outline.webhook;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.DocumentGrant;
import de.tum.cit.aet.hephaestus.connections.contract.Event;
import de.tum.cit.aet.hephaestus.connections.inbox.PayloadParsingException;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEvent;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventProof;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient.Deliveries;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConnectionResolver;
import java.util.Objects;
import java.util.Optional;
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
class OutlineDeliveryProof implements ProviderEventProof, Deliveries {
    private final OutlineConnectionResolver connections;
    private final ObjectMapper mapper;

    private record Reference(
            @Nullable DocumentGrant grant, @Nullable Removal removal) implements Event.Connection {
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
                    .map(source ->
                            new Reference(null, new Removal(source, deletion.type(), deletion.id(), deletion.at())))
                    .orElse(null);
        }
        return connections
                .forDelivery(id, sender.route())
                .filter(grant -> Objects.equals(workspaceId, grant.workspaceId()))
                .map(grant -> new Reference(grant, null))
                .orElse(null);
    }

    @Override
    public Optional<DocumentGrant> grant(Event.Connection connection) {
        return Optional.ofNullable(reference(connection).grant()).filter(connections::isCurrent);
    }

    @Override
    public Optional<Removal> removal(Event.Connection connection) {
        return Optional.ofNullable(reference(connection).removal());
    }

    @Override
    public void requireCurrent(DocumentGrant grant) {
        connections.requireCurrent(grant);
    }

    private static Reference reference(Event.Connection connection) {
        if (connection instanceof Reference reference) return reference;
        throw new IllegalArgumentException("Expected a proved delivery");
    }
}
