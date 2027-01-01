package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.modulith.NamedInterface;

/** A listener for personal messages also knows how to deliver the answer to its original recipient. */
@NamedInterface(name = "spi", propagate = false)
public interface DirectReplies {
    Set<Change<?, ?>> writes();

    /** The inbox records this address. The personal session receives only its ID. */
    @NamedInterface(name = "integrations", propagate = false)
    record Place(
            UUID id,
            Receiver receiver,
            long account,
            String sender,
            String channel,
            String message,
            Optional<String> thread,
            String revision,
            boolean removed) {
        public Place {
            if (account <= 0
                    || sender.isBlank()
                    || channel.isBlank()
                    || message.isBlank()
                    || revision.isBlank()
                    || thread.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Invalid direct message");
        }

        @Override
        public String toString() {
            return "Personal message place " + id;
        }
    }

    static Optional<DirectReplies> forClient(ConnectionClient client, Stream<Integration<?, ?, ?, ?>> providers) {
        var provider = client.principal().integration();
        return providers
                .filter(integration -> provider.equals(integration.provider()))
                .map(Integration::listen)
                .filter(DirectReplies.class::isInstance)
                .map(DirectReplies.class::cast)
                .findFirst();
    }

    boolean linked(Principal owner, Place place);

    default boolean linked(ConnectionClient client, Place place) {
        return client.receiver().equals(place.receiver()) && linked(client.principal(), place);
    }

    default Optional<String> deliver(ConnectionClient client, Delivery delivery, ProviderWriteGuard guard) {
        var place = delivery.place();
        if (!linked(client, place) || (place.removed() && delivery.text().isPresent())) return Optional.empty();
        return Requests.attempt(client, writes(), guard, writer -> send(writer, delivery));
    }

    /** Return the native message ID on acceptance, or empty on explicit refusal. A lost answer must throw. */
    Optional<String> send(ActionClient client, Delivery delivery);

    /** A native ID addresses an edit. Without text it addresses a removal. */
    @NamedInterface(name = "integrations", propagate = false)
    record Delivery(String key, Place place, Optional<String> nativeId, Optional<String> text) {
        public Delivery {
            if (key.isBlank()
                    || nativeId.filter(String::isBlank).isPresent()
                    || text.filter(String::isBlank).isPresent()
                    || (text.isEmpty() && nativeId.isEmpty()))
                throw new IllegalArgumentException("Invalid personal reply");
        }

        @Override
        public String toString() {
            return "Delivery[redacted]";
        }
    }
}
