package de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator;

import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHRepositoryCollaboratorEdge;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator.GitHubCollaboratorSyncService.CollaboratorListing.Outcome;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitHub repository collaborators via GraphQL API.
 * <p>
 * This service fetches collaborators via GraphQL and uses {@link GitHubUserProcessor}
 * to persist users, ensuring a single source of truth for user processing logic.
 */
@Service
public class GitHubCollaboratorSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubCollaboratorSyncService.class);
    private static final ListQuery<GHRepositoryCollaboratorEdge> COLLABORATORS = ListQuery.edges(
                    "GetRepositoryCollaborators", "repository.collaborators", GHRepositoryCollaboratorEdge.class)
            .allCounted();
    private static final String INTERNAL = "INTERNAL";

    private final RepositoryRepository repositoryRepository;
    private final RepositoryCollaboratorRepository collaboratorRepository;
    private final RepositoryObservationStore observations;
    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubCollaboratorSyncService(
            RepositoryRepository repositoryRepository,
            RepositoryCollaboratorRepository collaboratorRepository,
            RepositoryObservationStore observations,
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.repositoryRepository = repositoryRepository;
        this.collaboratorRepository = collaboratorRepository;
        this.observations = observations;
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.sourceWrites = sourceWrites;
        this.reads = reads;
    }

    /** One collaborator as GitHub listed them, with the permission the listing named. */
    public record ListedCollaborator(GitHubUserDTO user, RepositoryCollaborator.Permission permission) {}

    /**
     * What one listing of a repository's collaborators answered. Only {@link Outcome#COMPLETE} proves who can read the
     * repository: every page arrived without errors, the cursor moved on, the repository was the one asked about on
     * every page, and the distinct users match GitHub's count.
     */
    public record CollaboratorListing(
            SourceGrant grant,
            Outcome outcome,
            List<ListedCollaborator> collaborators,
            @Nullable Instant listedFrom,
            long generation) {

        public enum Outcome {
            COMPLETE,
            RATE_LIMITED,
            INCOMPLETE,
            /** GitHub answered that the repository does not exist or this credential cannot see it. */
            REPOSITORY_MISSING,
            /**
             * The complete collaborator listing is for an internal repository: enterprise members outside its organization can read it,
             * and no listing names them.
             */
            NOT_LISTABLE
        }

        public CollaboratorListing {
            collaborators = List.copyOf(collaborators);
        }

        static CollaboratorListing stopped(SourceGrant grant, Outcome outcome, List<ListedCollaborator> collaborators) {
            return new CollaboratorListing(grant, outcome, collaborators, null, 0);
        }
    }

    /**
     * Lists every collaborator of a repository through GraphQL, with every affiliation: outside collaborators, direct
     * collaborators and organization members who can read it.
     *
     * @param scopeId the workspace whose connection reads the list. It must still hold when the caller stores the answer
     * @param repositoryId the mirror repository to list
     * @param expectedNativeId GitHub's id of the repository the monitor names; a page about another one stops the listing
     */
    public CollaboratorListing listCollaborators(long scopeId, Long repositoryId, long expectedNativeId) {
        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        var path = repository == null
                ? null
                : GitHubRepositoryNameParser.parse(repository.getNameWithOwner())
                        .orElse(null);
        if (repository == null || path == null || !Objects.equals(repository.getNativeId(), expectedNativeId)) {
            log.warn("Skipped collaborator sync: reason=repositoryNotStored, repoId={}", repositoryId);
            return CollaboratorListing.stopped(grant, Outcome.INCOMPLETE, List.of());
        }

        // The shared listing can miss changes after the first page, so its proof dates from before that read.
        Instant listedFrom = Instant.now();
        List<ListedCollaborator> fetched = new ArrayList<>();
        Set<Long> distinctReaders = new HashSet<>();
        Set<Integer> counts = new HashSet<>();
        Set<String> visibilities = new HashSet<>();
        var args = new Arguments(
                Map.of("owner", path.owner(), "name", path.name()), Map.of(), new Page(LARGE_PAGE_SIZE, true));
        var stop = reads.pages(source, COLLABORATORS.of("repository.databaseId", expectedNativeId), args, page -> {
            var answered = page.answer().path("repository");
            visibilities.add(answered.path("visibility").stringValue("unknown"));
            counts.add(answered.at("/collaborators/totalCount").asInt(-1));
            for (var edge : page.items()) {
                GitHubUserDTO user = GitHubUserDTO.fromUser(edge.getNode());
                if (user == null || user.databaseId() == null) return Stop.UNREADABLE;
                fetched.add(new ListedCollaborator(user, parsePermission(edge.getPermission())));
                distinctReaders.add(user.databaseId());
            }
            return null;
        });
        // Internal repositories still need a complete collaborator mirror, but it omits enterprise readers.
        boolean internal = visibilities.contains(INTERNAL);
        // A user listed twice hides a user not listed at all, so the distinct users must match the count.
        if (stop == null
                && (counts.size() != 1
                        || distinctReaders.size() != fetched.size()
                        || !Set.of("PUBLIC", "PRIVATE", INTERNAL).containsAll(visibilities))) stop = Stop.UNREADABLE;
        if (stop == null)
            return new CollaboratorListing(
                    grant,
                    internal ? Outcome.NOT_LISTABLE : Outcome.COMPLETE,
                    fetched,
                    listedFrom,
                    repository.getReadersGeneration());
        var outcome = switch (stop) {
            case NOT_VISIBLE -> Outcome.REPOSITORY_MISSING;
            case RATE_LIMITED -> Outcome.RATE_LIMITED;
            case FAILED, OTHER_RESOURCE, UNREADABLE, HIDDEN_ENTRY, CANCELLED -> Outcome.INCOMPLETE;
        };
        log.warn(
                "Stopped collaborator listing: outcome={}, reason={}, repoId={}, listed={}",
                outcome,
                stop,
                repositoryId,
                fetched.size());
        return CollaboratorListing.stopped(grant, outcome, fetched);
    }

    /** An installation stop invalidates the shared listing after the caller has recorded any incomplete proof. */
    public void clearReadersListing(SourceGrant grant, long repositoryId) {
        sourceWrites.write(grant, () -> {
            observations.readersUnlisted(repositoryId);
            return null;
        });
    }

    /**
     * Only a complete listing replaces the shared mirror. Internal repositories also have a complete collaborator
     * list, even though it cannot prove the full set of enterprise readers for a workspace.
     */
    public int storeCollaborators(Long repositoryId, CollaboratorListing listing) {
        if (listing.outcome() != Outcome.COMPLETE && listing.outcome() != Outcome.NOT_LISTABLE) {
            sourceWrites.writeWithRetry(listing.grant(), () -> {
                observations.readersUnlisted(repositoryId);
                return null;
            });
            return 0;
        }
        Instant listedFrom = Objects.requireNonNull(listing.listedFrom());
        CollaboratorWrite written = sourceWrites.writeWithRetry(
                listing.grant(),
                () -> writeCollaborators(repositoryId, listing.collaborators(), listedFrom, listing.generation()));
        log.info(
                "Completed collaborator sync: repoId={}, collaboratorCount={}, removedCount={}",
                repositoryId,
                written.synced(),
                written.removed());
        return written.synced();
    }

    private record CollaboratorWrite(int synced, int removed) {}

    /**
     * Replaces the stored collaborators with a complete listing, and records it as proof of who may read the
     * repository.
     */
    private CollaboratorWrite writeCollaborators(
            Long repositoryId, List<ListedCollaborator> fetched, Instant listedFrom, long generation) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            return new CollaboratorWrite(0, 0);
        }
        // Claim the generation before writing any user or collaborator.
        if (!observations.readersListed(repositoryId, listedFrom, generation)) return new CollaboratorWrite(0, 0);
        long providerId = repository.getProviderId();
        Set<Long> syncedUserIds = new HashSet<>();
        int synced = 0;
        for (ListedCollaborator entry : fetched) {
            User user = userProcessor.findOrCreate(entry.user(), providerId);
            // An erased person is resolved and excluded: no relation, and stale removal deletes a stored one (#6185).
            if (user == null
                    || erased.erased(
                            providerId, Objects.requireNonNull(entry.user().getDatabaseId()))) {
                continue;
            }
            upsertCollaborator(repository, user, entry.permission());
            syncedUserIds.add(user.getId());
            synced++;
        }
        int removed = removeStaleCollaborators(repositoryId, syncedUserIds);
        return new CollaboratorWrite(synced, removed);
    }

    /**
     * Upserts a collaborator relationship between a repository and a user.
     *
     * @param repository the repository
     * @param user       the user
     * @param permission the permission level
     */
    private void upsertCollaborator(Repository repository, User user, RepositoryCollaborator.Permission permission) {
        Optional<RepositoryCollaborator> existing =
                collaboratorRepository.findByRepositoryIdAndUserId(repository.getId(), user.getId());

        if (existing.isPresent()) {
            // Update permission if changed
            RepositoryCollaborator collaborator = existing.get();
            collaborator.updatePermission(permission);
            collaboratorRepository.save(collaborator);
        } else {
            // Create new collaborator
            RepositoryCollaborator collaborator = new RepositoryCollaborator(repository, user, permission);
            collaboratorRepository.save(collaborator);
        }
    }

    /**
     * Parses a GraphQL GHRepositoryPermission to the entity Permission enum.
     *
     * @param permission the GraphQL permission enum
     * @return the entity Permission enum
     */
    private RepositoryCollaborator.Permission parsePermission(GHRepositoryPermission permission) {
        if (permission == null) {
            return RepositoryCollaborator.Permission.UNKNOWN;
        }
        return RepositoryCollaborator.Permission.fromGitHubValue(permission.name());
    }

    /**
     * Removes collaborators from the local database that no longer exist on GitHub.
     *
     * @param repositoryId   the repository ID
     * @param syncedUserIds  the set of user IDs that were synced from GitHub
     * @return number of stale collaborators removed
     */
    private int removeStaleCollaborators(Long repositoryId, Set<Long> syncedUserIds) {
        List<RepositoryCollaborator> existingCollaborators = collaboratorRepository.findByRepository_Id(repositoryId);
        int removedCount = 0;

        for (RepositoryCollaborator existing : existingCollaborators) {
            // If user ID was not in the sync results, it's stale
            if (!syncedUserIds.contains(existing.getUser().getId())) {
                collaboratorRepository.delete(existing);
                removedCount++;
                log.debug(
                        "Removed stale collaborator: repoId={}, userId={}",
                        repositoryId,
                        existing.getUser().getId());
            }
        }

        return removedCount;
    }
}
