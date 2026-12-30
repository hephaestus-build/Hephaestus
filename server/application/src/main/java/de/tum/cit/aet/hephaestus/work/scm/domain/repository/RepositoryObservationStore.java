package de.tum.cit.aet.hephaestus.work.scm.domain.repository;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks.RepositorySourceLocks;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.work.contract.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Credential;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.Observations;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.PublicProofs;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.ReadersRead;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadersProvider.RepositoryReads;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/** Stores an authenticated provider observation, including its access decision and shared metadata. */
@Service
public class RepositoryObservationStore implements Observations {

    /**
     * Not a column: tells the database whether it may keep the path of the repository, which names its owner. An answer
     * that does not say who owns the repository leaves the key out, and then the database keeps no new path.
     */
    public static final String OWNED_BY_PERSON = "owned_by_person";

    public enum Kind {
        PUBLIC,
        PRIVATE,
        NOT_FOUND,
        METADATA
    }

    public record Observation(
            Kind kind,
            Repository.@Nullable Visibility visibility,
            @Nullable Map<String, @Nullable Object> patch,
            boolean deleteMirror) {
        private Observation(
                Kind kind, Repository.@Nullable Visibility visibility, @Nullable Map<String, @Nullable Object> patch) {
            this(kind, visibility, patch, false);
        }

        public static Observation deleted() {
            return new Observation(Kind.PRIVATE, Repository.Visibility.PRIVATE, null, true);
        }

        public static Observation metadata(Map<String, @Nullable Object> patch) {
            return new Observation(Kind.METADATA, null, patch);
        }

        public static Observation read(
                ReadersRead read, Repository.Visibility visibility, Map<String, @Nullable Object> patch) {
            if (visibility != Repository.Visibility.PUBLIC) {
                return new Observation(Kind.PRIVATE, visibility, patch);
            }
            return read.syncTargetId() == null ? metadata(patch) : new Observation(Kind.PUBLIC, visibility, patch);
        }

        public static Observation privateRepository() {
            return new Observation(Kind.PRIVATE, Repository.Visibility.PRIVATE, null);
        }

        public static Observation notFound() {
            return new Observation(Kind.NOT_FOUND, null, null);
        }
    }

    /** A stale path can accompany a committed access restriction. Callers must not reconcile that path. */
    public record Result(boolean applied, @Nullable Repository repository) {}

    private final RepositoryObservationQueries queries;
    private final PublicProofs publicProofs;
    private final RepositorySources sources;
    private final RepositorySourceLocks locks;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ObjectMapper mapper;
    private final ApplicationEventPublisher events;

    RepositoryObservationStore(
            RepositoryObservationQueries queries,
            PublicProofs publicProofs,
            RepositorySources sources,
            RepositorySourceLocks locks,
            ObjectMapper mapper,
            ApplicationEventPublisher events) {
        this.queries = queries;
        this.publicProofs = publicProofs;
        this.sources = sources;
        this.locks = locks;
        this.mapper = mapper;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public boolean isPublic(long repositoryId) {
        Repository repository = Objects.requireNonNull(entityManager).find(Repository.class, repositoryId);
        return repository != null && repository.isPublicOnProvider();
    }

    public static Map<String, @Nullable Object> path(String fullName, String name, String url) {
        var patch = new HashMap<String, @Nullable Object>();
        patch.put("name_with_owner", fullName);
        patch.put("name", name);
        patch.put("html_url", url);
        return patch;
    }

    /** This authority is only for a verified provider event, which cannot establish a public proof. */
    public static ReadersRead providerEvent(long provider, long nativeId, Instant receivedAt) {
        return new ReadersRead(0L, null, nativeId, provider, -1L, receivedAt);
    }

    public Instant databaseTime() {
        return queries.databaseTime();
    }

    @Override
    @Transactional(readOnly = true)
    public RepositoryReads capture(long workspace, long provider, long connectionId, @Nullable Long monitor) {
        var capture = sources.capture(workspace, provider, connectionId);
        if (!(capture instanceof RepositorySources.Access source)) {
            var requestedAt =
                    capture == RepositorySources.Missing.UNREGISTERED_PROVIDER ? Instant.EPOCH : databaseTime();
            return new RepositoryReads(workspace, provider, requestedAt, Map.of());
        }
        var credential = new Credential(
                source.connectionId(),
                source.credentialGeneration(),
                source.lifecycleGeneration(),
                source.generation());
        var reads = new HashMap<Long, ReadersRead>();
        for (var snapshot : queries.capture(workspace, source.connectionId(), provider, monitor)) {
            reads.put(
                    snapshot.nativeId(),
                    new ReadersRead(
                            workspace,
                            snapshot.monitorId(),
                            snapshot.nativeId(),
                            provider,
                            snapshot.proofGeneration(),
                            source.observedAt(),
                            credential));
        }
        return new RepositoryReads(workspace, provider, source.observedAt(), Map.copyOf(reads), credential);
    }

    @Override
    @Transactional
    public void recordLoss(ReadersRead read) {
        apply(read, Observation.notFound());
    }

    @Transactional
    public Result observe(ReadersRead read, Observation observation) {
        return apply(read, observation);
    }

    /**
     * Claim the repository row before changing any collaborator. A removal or a competing listing that committed
     * during the provider read changes the generation. In that case the caller must discard the entire answer.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean readersListed(long repositoryId, Instant listedFrom, long generation) {
        return queries.markReadersListed(repositoryId, listedFrom, generation) == 1;
    }

    /** A direct removal deletes its exact grant under this lock. Indirect access requires a fresh listing. */
    @Transactional
    public void invalidateReaderListings(long providerId, List<Long> nativeIds, boolean clearProof) {
        if (!nativeIds.isEmpty()) queries.invalidateReaderListings(providerId, nativeIds, clearProof);
    }

    /**
     * The stored collaborators of the repository no longer prove who may read it. It always writes the row, even when
     * the time is already empty, so it waits for a listing that holds the row lock: a grant written after it can then
     * never share that listing's time.
     */
    @Transactional
    public void readersUnlisted(long repositoryId) {
        queries.clearReadersListed(repositoryId);
    }

    /** Narrows a known mirror after a public check that the caller verified under the connection lifecycle lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void restrictPublicAccess(long providerId, long repositoryId, Instant checkedAt) {
        queries.nativeIdOf(repositoryId)
                .ifPresent(nativeId -> endingPublicTurns(
                        providerId, nativeId, () -> queries.restrictPublicAccess(providerId, repositoryId, checkedAt)));
    }

    /**
     * Stores who may open the issues, the merge requests and the files of a project. Null replaces a known level: a setting that
     * can no longer be read may have changed.
     *
     * @param readAt the time before the provider was asked
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void featureAccess(
            long repositoryId,
            Repository.@Nullable FeatureAccess issues,
            Repository.@Nullable FeatureAccess mergeRequests,
            Repository.@Nullable FeatureAccess files,
            Instant readAt) {
        queries.storeFeatureAccess(
                repositoryId,
                issues == null ? null : issues.name(),
                mergeRequests == null ? null : mergeRequests.name(),
                files == null ? null : files.name(),
                readAt);
    }

    private Result apply(ReadersRead read, Observation observation) {
        if (observation.deleteMirror()) {
            if (read.scopeId() != 0 || read.credential() != null || read.syncTargetId() != null) {
                return new Result(false, null);
            }
            long deleted = endingPublicTurns(read.providerId(), read.repositoryNativeId(), () -> {
                var id = queries.lockForDeletion(read.providerId(), read.repositoryNativeId(), read.requestedAt());
                if (id.isEmpty()) return -1;
                var entities = Objects.requireNonNull(entityManager);
                entities.remove(entities.getReference(Repository.class, id.get()));
                entities.flush();
                return id.get();
            });
            return new Result(deleted > 0, null);
        }
        var credential = read.credential();
        RepositorySources.Answer answer = null;
        if (read.scopeId() != 0) {
            if (credential == null) return new Result(false, null);
            answer = locks.lockRepositoryAnswer(
                            read.scopeId(),
                            read.providerId(),
                            credential.connectionId(),
                            credential.generation(),
                            credential.lifecycleGeneration())
                    .orElse(null);
            boolean restricts = observation.kind() == Kind.PRIVATE || observation.kind() == Kind.NOT_FOUND;
            if (answer == null || (!restricts && answer.access().credentialRefused())) return new Result(false, null);
        }
        boolean current = answer != null
                && credential != null
                && Objects.equals(credential.accessGeneration(), answer.access().generation());
        Instant changedAt = answer == null ? null : answer.access().changedAt();
        boolean publicProvesAccess = answer != null && answer.publicRepositoryProvesAccess();
        var entities = Objects.requireNonNull(entityManager);
        entities.flush();
        LongSupplier write = () -> queries.applyObservation(
                read,
                observation.kind().name(),
                observation.visibility() == null
                        ? null
                        : observation.visibility().name(),
                observation.patch() == null ? null : mapper.writeValueAsString(observation.patch()),
                new RepositoryObservationQueries.Access(current, changedAt, publicProvesAccess));
        long id = switch (observation.kind()) {
            case PRIVATE, NOT_FOUND -> endingPublicTurns(read.providerId(), read.repositoryNativeId(), write);
            case PUBLIC, METADATA -> write.getAsLong();
        };
        if (id <= 0) return new Result(id == 0, null);
        var repository = entities.find(Repository.class, id);
        // A caller may already have loaded this mirror in the same accumulation transaction.
        if (repository != null) entities.refresh(repository);
        return new Result(true, repository);
    }

    /** Ends the running turns of each workspace for which this write ends the proof that the repository is public. */
    private long endingPublicTurns(long providerId, long nativeId, LongSupplier write) {
        var before = publicProofs.workspacesWithPublicProof(providerId, nativeId);
        long result = write.getAsLong();
        if (before.isEmpty()) return result;
        var after = Set.copyOf(publicProofs.workspacesWithPublicProof(providerId, nativeId));
        before.stream()
                .filter(workspaceId -> !after.contains(workspaceId))
                .forEach(workspaceId -> events.publishEvent(new AgentContextChangedEvent(workspaceId)));
        return result;
    }
}
