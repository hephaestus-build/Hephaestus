package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/** Resolved references. Evidence, audience and consent belong to the decision. */
@NamedInterface(name = "integrations", propagate = false)
public sealed interface ActionInput {
    Address address();

    @NamedInterface(name = "integrations", propagate = false)
    record Address(String item, Optional<String> thread) implements ActionHandler.Target {
        public Address {
            if (item.isBlank() || thread.filter(String::isBlank).isPresent())
                throw new IllegalArgumentException("Invalid action address");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Comment(Address address, Optional<String> place, String text, Optional<String> provenance)
            implements ActionInput {
        public Comment(Address address, Optional<String> place, String text) {
            this(address, place, text, Optional.empty());
        }
    }

    /** Where a reply is shown. Every tool shows it in the thread of its address. */
    @NamedInterface(name = "integrations", propagate = false)
    enum Reach {
        THREAD,
        /** As a new message outside every thread. */
        TOP,
        /** In the thread, and outside it too. */
        BOTH
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Reply(Address address, String text, Optional<String> provenance, Reach reach) implements ActionInput {
        public Reply(Address address, String text, Optional<String> provenance) {
            this(address, text, provenance, Reach.THREAD);
        }

        public Reply(Address address, String text) {
            this(address, text, Optional.empty());
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record React(Address address, Location message, String emoji) implements ActionInput {}

    @NamedInterface(name = "integrations", propagate = false)
    record Edit(Address address, String originalKey, Location message, String text, Optional<String> provenance)
            implements ActionInput {
        public Edit(Address address, String originalKey, Location message, String text) {
            this(address, originalKey, message, text, Optional.empty());
        }
    }
    /** Resolve removal with the binding of the original delivery, including a reaction. */
    @NamedInterface(name = "integrations", propagate = false)
    record Remove(Address address, String originalKey) implements ActionInput {}

    @NamedInterface(name = "integrations", propagate = false)
    record Resolve(Address address) implements ActionInput {}

    @NamedInterface(name = "integrations", propagate = false)
    record Reopen(Address address) implements ActionInput {}

    @NamedInterface(name = "integrations", propagate = false)
    record DirectMessage(long accountId, String subject, String text) implements ActionHandler.Destination {
        public DirectMessage {
            if (accountId <= 0 || subject.isBlank() || text.isBlank())
                throw new IllegalArgumentException("A direct message needs an account, its linked identity and text");
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Announce(Address address, UUID review) implements ActionInput {}

    default void validate() {
        Objects.requireNonNull(address());
        boolean invalid = switch (this) {
            case Comment c ->
                c.text().isBlank() || c.place().filter(String::isBlank).isPresent();
            case Reply r -> r.text().isBlank() || r.address().thread().isEmpty() || r.reach() == null;
            case React r -> r.emoji().isBlank() || r.message() == null;
            case Edit e -> e.text().isBlank() || e.originalKey().isBlank() || e.message() == null;
            case Remove r -> r.originalKey().isBlank();
            case Resolve r -> r.address().thread().isEmpty();
            case Reopen r -> r.address().thread().isEmpty();
            case Announce a -> a.review() == null;
        };
        if (invalid) throw new IllegalArgumentException("Incomplete action input");
    }
}
