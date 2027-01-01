package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection.Grant;
import java.util.Locale;
import org.springframework.modulith.NamedInterface;

/**
 * What authorized a piece of work: one connection, between one connect and its disconnect, with one credential.
 *
 * <p>Read it before a provider call and give it to {@link ConnectionLocks#share} in the transaction that writes the
 * answer, or to {@link ConnectionLocks#hold} if that transaction changes the connection. A disconnect, a reconnect and
 * a replaced credential each end it. A changed configuration does not: compare {@link LockedConnection#version} for that.
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionFencingToken(
        long connectionId, IntegrationKind kind, long lifecycleGeneration, long credentialGeneration) {
    public static ConnectionFencingToken from(Grant grant) {
        var path = grant.connection().tool();
        var kind = IntegrationKind.fromName(path.toUpperCase(Locale.ROOT));
        if (!kind.path().equals(path)) throw new IllegalArgumentException("Invalid connection tool");
        return new ConnectionFencingToken(
                grant.connection().connectionId(), kind, grant.lifecycleGeneration(), grant.credentialGeneration());
    }
}
