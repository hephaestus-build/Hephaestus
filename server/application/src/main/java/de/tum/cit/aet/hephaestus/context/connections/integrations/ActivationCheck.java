package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;

/**
 * Reads the provider again after a connection became active. The connection was decided on an earlier read, and the
 * provider can end or suspend the access between that read and the commit. Its event then finds no connection.
 *
 * <p>The tool reports what it reads. Connection decides what that means for the connection. A tool that has nothing to
 * read again leaves this contract out.
 */
public interface ActivationCheck {
    IntegrationKind kind();

    /**
     * Runs without a transaction, at least once for each activation. The connection can have ended since.
     *
     * @throws RuntimeException if the provider does not answer, so that Connection asks again later
     */
    void check(long workspaceId, long connectionId);
}
