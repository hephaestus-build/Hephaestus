package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ActionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import java.util.Optional;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** A listener for personal messages also knows how to deliver the answer to its original recipient. */
@NamedInterface(name = "spi", propagate = false)
public interface DirectReplies {
    Set<Change<?, ?>> writes();

    /** Check the linked account, the private channel and the message the person sent. */
    boolean permits(Principal owner, long account, String channel, String answers);

    /** Return the native message ID on acceptance, or empty on explicit refusal. A lost answer must throw. */
    Optional<String> send(ActionClient client, Delivery delivery);

    /** A native ID addresses an edit. Without text it addresses a removal. */
    @NamedInterface(name = "integrations", propagate = false)
    record Delivery(
            String key,
            String channel,
            String answers,
            Optional<String> thread,
            Optional<String> nativeId,
            Optional<String> text) {
        public Delivery {
            if (key.isBlank()
                    || channel.isBlank()
                    || answers.isBlank()
                    || thread.filter(String::isBlank).isPresent()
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
