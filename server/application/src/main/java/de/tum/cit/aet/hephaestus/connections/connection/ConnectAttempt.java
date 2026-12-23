package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a person started when they went to a provider to approve a connection, and what the workspace had then.
 *
 * @param actorAccountId the account that started it. The return from the provider arrives unauthenticated, so this says
 *     whose role to check and whom the history names
 * @param connectionId the connection that the person reconnects, null for a first connection
 * @param lifecycleGeneration of that connection, or without one the sum over the workspace's connections of the kind.
 *     Each state change raises it, so a changed value means that the workspace moved on after the person started
 */
public record ConnectAttempt(
        long workspaceId,
        IntegrationKind kind,
        Instant issuedAt,
        long actorAccountId,
        @Nullable Long connectionId,
        long lifecycleGeneration) {
    public ConnectAttempt(long workspaceId, IntegrationKind kind, Instant issuedAt, long actorAccountId) {
        this(workspaceId, kind, issuedAt, actorAccountId, null, 0);
    }
}
