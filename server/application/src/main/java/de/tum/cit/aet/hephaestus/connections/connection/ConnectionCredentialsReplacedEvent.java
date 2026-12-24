package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The stored bearer credential changed; contains no credential material.
 *
 * @param endedProblem the problem of the old credential that stopped the syncs, or null if they ran. It is also null in
 *                     an event that an earlier version stored
 */
@NamedInterface(name = "connection", propagate = false)
public record ConnectionCredentialsReplacedEvent(
        long connectionId,
        long workspaceId,
        IntegrationKind kind,
        @Nullable ConnectionProblemType endedProblem) {}
