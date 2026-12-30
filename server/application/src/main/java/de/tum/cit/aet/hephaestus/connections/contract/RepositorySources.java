package de.tum.cit.aet.hephaestus.connections.contract;

import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public interface RepositorySources {
    /**
     * The identity provider of the workspace's active repository source, once anything from that server was recorded.
     *
     * @throws IllegalStateException when the workspace has more than one active source connection
     */
    Optional<Long> providerId(long workspaceId);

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
}
