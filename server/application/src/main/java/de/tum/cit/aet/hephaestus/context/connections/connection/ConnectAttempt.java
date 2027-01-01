package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What a person started when they went to a provider to approve a connection, and what the workspace had then.
 *
 * @param actorAccountId the account that started it. The return from the provider arrives unauthenticated, so this says
 *     whose role to check and whom the history names
 * @param connectionId the connection that the person reconnects, null for a first connection
 * @param lifecycleGeneration of that connection, or without one the sum over the workspace's connections of the kind.
 *     The first activation of an installation can precede its callback and does not count in the sum
 */
public record ConnectAttempt(
        long workspaceId,
        IntegrationKind kind,
        Instant issuedAt,
        long actorAccountId,
        @Nullable Long connectionId,
        long lifecycleGeneration,
        @Nullable UUID appId) {
    public ConnectAttempt(
            long workspaceId,
            IntegrationKind kind,
            Instant issuedAt,
            long actorAccountId,
            @Nullable Long connectionId,
            long lifecycleGeneration) {
        this(workspaceId, kind, issuedAt, actorAccountId, connectionId, lifecycleGeneration, null);
    }

    public ConnectAttempt(long workspaceId, IntegrationKind kind, Instant issuedAt, long actorAccountId) {
        this(workspaceId, kind, issuedAt, actorAccountId, null, 0);
    }
}
