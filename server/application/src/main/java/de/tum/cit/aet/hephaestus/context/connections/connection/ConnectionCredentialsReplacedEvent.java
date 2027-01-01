package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * The stored bearer credential changed; contains no credential material.
 *
 * @param endedProblem the problem of the old credential that stopped the syncs, or null if they ran. It is also null in
 *                     an event that an earlier version stored
 * @param replacedAt when the problem ended, or null if there was none. A connection that was activated later has its own read, so
 *                   the webhook check then requests none
 */
public record ConnectionCredentialsReplacedEvent(
        long connectionId,
        long workspaceId,
        @ContentFree IntegrationKind kind,
        @Nullable ConnectionProblemType endedProblem,
        @Nullable Instant replacedAt) {}
