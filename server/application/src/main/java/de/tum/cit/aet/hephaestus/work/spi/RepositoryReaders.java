package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.workspaces.spi.ProofReason;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a provider proved about the readers of a monitored repository. An answer applies only if no other answer applied
 * since its read began and the monitor still names the same repository.
 */
public interface RepositoryReaders {
    interface Observations {
        RepositoryReads capture(long workspace, long provider, long connectionId, @Nullable Long monitor);

        void recordLoss(ReadersRead read);
    }

    interface PublicProofs {
        /** The workspaces whose monitor holds a proof that the provider's repository is public, in id order. */
        List<Long> workspacesWithPublicProof(long providerId, long nativeId);
    }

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
            long providerId,
            long generation,
            Instant requestedAt,
            @Nullable Credential credential) {
        public ReadersRead(
                Long scopeId,
                @Nullable Long syncTargetId,
                long repositoryNativeId,
                long providerId,
                long generation,
                Instant requestedAt) {
            this(scopeId, syncTargetId, repositoryNativeId, providerId, generation, requestedAt, null);
        }
    }

    /** The monitors and database time captured before a request that can return several repositories. */
    record RepositoryReads(
            Long scopeId,
            long providerId,
            Instant requestedAt,
            Map<Long, ReadersRead> monitors,
            @Nullable Credential credential) {
        public RepositoryReads(Long scopeId, long providerId, Instant requestedAt, Map<Long, ReadersRead> monitors) {
            this(scopeId, providerId, requestedAt, monitors, null);
        }

        public ReadersRead forRepository(long nativeId) {
            var monitored = monitors.get(nativeId);
            return monitored != null
                    ? monitored
                    : new ReadersRead(scopeId, null, nativeId, providerId, -1, requestedAt, credential);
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
