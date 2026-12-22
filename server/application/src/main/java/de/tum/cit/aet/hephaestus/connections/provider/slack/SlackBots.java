package de.tum.cit.aet.hephaestus.connections.provider.slack;

import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import java.util.Optional;

/** The verified bot of an active Slack connection. A credential that no key reads is a {@link CredentialUnreadableException}. */
public interface SlackBots {
    /** One credential snapshot from the pinned active installation, including its verified bot user. */
    Optional<SlackBotCredential> find(long workspaceId, long connectionId, String teamId);

    /** The verified bot for restore, without changing the credential's readability status. */
    Optional<SlackBotCredential> findForRestore(long workspaceId, String teamId);

    record SlackBotCredential(String userId, BearerToken credential) {}
}
