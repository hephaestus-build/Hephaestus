package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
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
        for (var kind : IntegrationKind.values()) {
            if (kind.path().equals(grant.connection().tool()))
                return new ConnectionFencingToken(
                        grant.connection().connectionId(),
                        kind,
                        grant.lifecycleGeneration(),
                        grant.credentialGeneration());
        }
        throw new IllegalArgumentException("Unknown connection tool");
    }
}
