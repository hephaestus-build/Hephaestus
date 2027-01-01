package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a provider proved about the readers of a monitored repository. An answer applies only if no other answer applied
 * since its read began and the monitor still names the same repository.
 */
public interface RepositoryReaders {
    /**
     * The credential of one read, and the number of the access that the connection had when the read began.
     *
     * @param accessGeneration null if the read did not ask for it. Such a read can end a proof but cannot give one
     */
    record Credential(
            long connectionId,
            long generation,
            long lifecycleGeneration,
            @Nullable Long accessGeneration) {}

    /** One provider read of a repository, begun for one monitor before it asked the provider. */
    record ReadersRead(
            Long scopeId,
            @Nullable Long syncTargetId,
            long repositoryNativeId,
            long serverId,
            long generation,
            Instant requestedAt,
            @Nullable Credential credential) {
        public ReadersRead(
                Long scopeId,
                @Nullable Long syncTargetId,
                long repositoryNativeId,
                long serverId,
                long generation,
                Instant requestedAt) {
            this(scopeId, syncTargetId, repositoryNativeId, serverId, generation, requestedAt, null);
        }
    }

    /** The monitors and database time captured before a request that can return several repositories. */
    record RepositoryReads(
            Long scopeId,
            long serverId,
            Instant requestedAt,
            Map<Long, ReadersRead> monitors,
            @Nullable Credential credential) {
        public RepositoryReads(Long scopeId, long serverId, Instant requestedAt, Map<Long, ReadersRead> monitors) {
            this(scopeId, serverId, requestedAt, monitors, null);
        }

        public ReadersRead forRepository(long nativeId) {
            var monitored = monitors.get(nativeId);
            return monitored != null
                    ? monitored
                    : new ReadersRead(scopeId, null, nativeId, serverId, -1, requestedAt, credential);
        }
    }

    /** What one listing of a repository's readers on the provider answered. */
    sealed interface ReaderListing {
        /** Every reader, by the provider's native user id; the listing reached its end and checked its count. */
        record Listed(Set<Long> readerNativeIds) implements ReaderListing {
            public Listed {
                readerNativeIds = Set.copyOf(readerNativeIds);
            }
        }

        /** The listing stopped before its end, with {@link ProofReason#RATE_LIMITED} or {@link ProofReason#LISTING_INCOMPLETE}. */
        record Stopped(ProofReason reason) implements ReaderListing {
            public Stopped {
                if (reason != ProofReason.RATE_LIMITED && reason != ProofReason.LISTING_INCOMPLETE) {
                    throw new IllegalArgumentException(
                            "A stopped listing waits for a rate limit or a full answer: " + reason);
                }
            }
        }

        /** The provider cannot list every reader, such as of an internal repository, or refuses them to the credential. */
        record NotListable() implements ReaderListing {}
    }
}
