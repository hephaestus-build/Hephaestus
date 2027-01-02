package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** A linked account can permit a connection to start a conversation with that exact identity. */
@NamedInterface(name = "spi", propagate = false)
public interface DirectMessagePermission {
    @NamedInterface(name = "integrations", propagate = false)
    record Recipient(Principal owner, String subject) {
        public Recipient {
            if (owner.connection() <= 0 || subject.isBlank()) throw new IllegalArgumentException("Invalid recipient");
        }
    }

    /** Empty when no single destination has permission. */
    Optional<Recipient> recipient(long workspaceId, long accountId);

    boolean allows(Principal owner, long accountId, String subject);
}
