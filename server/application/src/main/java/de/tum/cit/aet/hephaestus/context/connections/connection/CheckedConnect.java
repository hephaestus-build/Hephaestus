package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;

/** A credential that the provider confirmed, with what it may connect. */
public sealed interface CheckedConnect {
    CredentialBundle credentials();

    /** The check supplies the configuration it verified, including on a reinstall. */
    record Install(CredentialBundle credentials, ConnectionConfig config) implements CheckedConnect {}

    /**
     * Reuse the disconnected source and its scope. Its settings are read in the transaction that connects it, so a
     * change after the credential check is kept.
     *
     * @param account the type and current login or path that the provider verified
     * @param confirmed the settings that the credential check read
     */
    record ReconnectSource(
            CredentialBundle credentials, long connectionId, TokenCheck.Account account, ConnectionConfig confirmed)
            implements CheckedConnect {}
}
