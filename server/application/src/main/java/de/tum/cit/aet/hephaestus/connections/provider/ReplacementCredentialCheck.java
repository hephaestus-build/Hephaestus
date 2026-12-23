package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * Asks the provider whether a new token still reads what a connection reads, before the token replaces the stored
 * one. The token may belong to another account than the stored one: a new GitLab group token always does.
 */
@NamedInterface(name = "spi", propagate = false)
public interface ReplacementCredentialCheck {
    IntegrationKind kind();

    /**
     * External lookup only, with no local write. Callers recheck the connection before they store the token.
     *
     * @param serverUrl the provider server that the connection names, or null when it names none
     * @param groupId the provider's ID of the one group that the connection follows, or null for a kind without one
     * @throws org.springframework.web.server.ResponseStatusException 422 with a sentence for the admin when the
     *     provider refuses the token or the token does not reach the connection's work, 502 when the provider cannot
     *     answer
     */
    void requireAccess(
            WorkspaceConnectionRef connection, @Nullable String serverUrl, @Nullable Long groupId, String token);
}
