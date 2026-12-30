package de.tum.cit.aet.hephaestus.connections.contract;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface RepositorySources {
    /** The registered identity provider of the sole active source. */
    Optional<Long> providerId(long workspaceId);

    /** The registered identity provider of the sole active source of this kind. */
    Optional<Long> providerId(long workspaceId, IntegrationKind kind);

    /** Registered provider IDs by active connection ID. Server aliases stay separate. */
    Map<Long, Long> providerIds(long workspaceId);

    /** The named source while it is active at this provider. */
    Capture capture(long workspaceId, long providerId, long connectionId);

    /** The source whose credential can start a read. Ambiguous sources cannot start one. */
    Capture capture(long workspaceId, long providerId);

    sealed interface Capture permits Access, Missing {}

    enum Missing implements Capture {
        UNREGISTERED_PROVIDER,
        NO_ACTIVE_SOURCE
    }

    record Answer(Access access, boolean publicRepositoryProvesAccess) {}

    record Access(
            long connectionId,
            long credentialGeneration,
            long lifecycleGeneration,
            long generation,
            @Nullable Instant changedAt,
            boolean credentialRefused,
            boolean syncBlocked,
            Instant observedAt)
            implements Capture {
        public boolean permitsListing(@Nullable Long requestedGeneration) {
            return !syncBlocked && requestedGeneration != null && generation == requestedGeneration;
        }
    }
    /** Requires an active workspace and access that the provider has not suspended. */
    Optional<Connection.Grant> requestGrant(long workspaceId);

    Optional<Connection.Grant> requestGrant(long workspaceId, long connectionId);

    /** Only a newer credential of the same active connection and lifecycle. */
    Optional<Connection.Grant> renewed(Connection.Grant start);
}
