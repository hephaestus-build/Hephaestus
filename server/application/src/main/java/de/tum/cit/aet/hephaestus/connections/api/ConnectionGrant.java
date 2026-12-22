package de.tum.cit.aet.hephaestus.connections.api;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;

/**
 * What authorized a piece of work: one connection, between one connect and its disconnect, with one credential.
 *
 * <p>Read it before a provider call and give it to {@link ConnectionGrants#hold} in the transaction that writes the
 * answer. A disconnect, a reconnect and a replaced credential each end it. A changed configuration does not: compare
 * {@link HeldConnection#version} for that.
 */
public record ConnectionGrant(
        long connectionId, IntegrationKind kind, long lifecycleGeneration, long credentialGeneration) {}
