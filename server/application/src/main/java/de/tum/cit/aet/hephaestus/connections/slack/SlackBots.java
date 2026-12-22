package de.tum.cit.aet.hephaestus.connections.slack;

import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** The verified bot of an active Slack connection. A credential that no key reads is a {@link CredentialUnreadableException}. */
@NamedInterface(name = "api", propagate = false)
public interface SlackBots {
    /** One credential snapshot from the pinned active installation, including its verified bot user. */
    Optional<BoundBot> find(long workspaceId, long connectionId, String teamId);

    /** The verified bot for restore, without changing the credential's readability status. */
    Optional<BoundBot> findForRestore(long workspaceId, String teamId);

    @NamedInterface(name = "api", propagate = false)
    record BoundBot(String userId, BearerToken credential) {}
}
