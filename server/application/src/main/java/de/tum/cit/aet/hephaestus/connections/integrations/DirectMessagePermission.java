package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import org.springframework.modulith.NamedInterface;

/** A linked account can permit a connection to start a conversation with that exact identity. */
@NamedInterface(name = "spi", propagate = false)
public interface DirectMessagePermission {
    boolean allows(Principal owner, long accountId, String subject);
}
