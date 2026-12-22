package de.tum.cit.aet.hephaestus.connections;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.access.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.access.LockedConnection;

/**
 * What authorized a piece of work: one connection, between one connect and its disconnect, with one credential.
 *
 * <p>Read it before a provider call and give it to {@link ConnectionLocks#share} in the transaction that writes the
 * answer, or to {@link ConnectionLocks#hold} if that transaction changes the connection. A disconnect, a reconnect and
 * a replaced credential each end it. A changed configuration does not: compare {@link LockedConnection#version} for that.
 */
public record ConnectionFencingToken(
        long connectionId, IntegrationKind kind, long lifecycleGeneration, long credentialGeneration) {}
