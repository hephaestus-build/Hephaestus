package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/**
 * A stored credential exists but cannot be decrypted with the keys this server runs with. That is a
 * state of the connection, not a failure of the request that met it: the operator either restores
 * the key the credential was written with or replaces the credential, and until then every request
 * that needs the plaintext gets this answer.
 */
@NamedInterface(name = "connection", propagate = false)
public class CredentialUnreadableException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long connectionId;
    private final transient IntegrationKind kind;

    public CredentialUnreadableException(long connectionId, IntegrationKind kind, Throwable cause) {
        super(
                "The stored " + kind.path() + " credential of connection "
                        + connectionId
                        + " cannot be read with the current encryption keys of the server. Replace the credential."
                        + " If someone changed the key by mistake, restore the key that encrypted the credential.",
                cause);
        this.connectionId = connectionId;
        this.kind = kind;
    }

    public long connectionId() {
        return connectionId;
    }

    public IntegrationKind kind() {
        return kind;
    }
}
