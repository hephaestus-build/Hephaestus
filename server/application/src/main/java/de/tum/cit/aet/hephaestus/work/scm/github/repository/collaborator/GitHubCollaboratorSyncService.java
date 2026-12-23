package de.tum.cit.aet.hephaestus.work.scm.github.repository.collaborator;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.JITTER_FACTOR;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_INITIAL_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_RETRIES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmTransportErrors;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryObservationStore;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlErrorUtils;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRepositoryCollaboratorConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRepositoryCollaboratorEdge;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * Service for synchronizing GitHub repository collaborators via GraphQL API.
 * <p>
 * This service fetches collaborators via GraphQL and uses {@link GitHubUserProcessor}
 * to persist users, ensuring a single source of truth for user processing logic.
 */
@Service
public class GitHubCollaboratorSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubCollaboratorSyncService.class);
    private static final String GET_COLLABORATORS_DOCUMENT = "GetRepositoryCollaborators";

    private final RepositoryRepository repositoryRepository;
    private final RepositoryCollaboratorRepository collaboratorRepository;
    private final RepositoryObservationStore observations;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final GitHubSyncProperties syncProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final SourceWrites sourceWrites;
    private static final int MAX_RETRY_ATTEMPTS = 3;

    public GitHubCollaboratorSyncService(
            RepositoryRepository repositoryRepository,
            RepositoryCollaboratorRepository collaboratorRepository,
            RepositoryObservationStore observations,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            GitHubSyncProperties syncProperties,
            GitHubExceptionClassifier exceptionClassifier,
            GitHubGraphQlSyncCoordinator graphQlSyncHelper,
            SourceWrites sourceWrites) {
        this.repositoryRepository = repositoryRepository;
        this.collaboratorRepository = collaboratorRepository;
        this.observations = observations;
        this.graphQlClientProvider = graphQlClientProvider;
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.syncProperties = syncProperties;
        this.exceptionClassifier = exceptionClassifier;
        this.graphQlSyncHelper = graphQlSyncHelper;
        this.sourceWrites = sourceWrites;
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
     * @param scopeId the scope ID for authentication
     * @param repositoryId the mirror repository to list
     * @param expectedNativeId GitHub's id of the repository the monitor names; a page about another one stops the listing
     */
    public CollaboratorListing listCollaborators(Long scopeId, Long repositoryId, long expectedNativeId) {
        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            log.debug("Skipped collaborator sync: reason=repositoryNotFound, repoId={}", repositoryId);
            return CollaboratorListing.stopped(grant, CollaboratorListing.Outcome.INCOMPLETE, List.of());
        }

        String nameWithOwner = repository.getNameWithOwner();
        String safeNameWithOwner = Objects.requireNonNull(sanitizeForLog(nameWithOwner));
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(nameWithOwner);
        if (parsedName.isEmpty()) {
            log.warn("Skipped collaborator sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return CollaboratorListing.stopped(grant, CollaboratorListing.Outcome.INCOMPLETE, List.of());
        }
        String owner = parsedName.get().owner();
        String name = parsedName.get().name();

        // The shared listing can miss changes after the first page, so its proof dates from before that read.
        Instant listedFrom = Instant.now();
        List<ListedCollaborator> fetched = new ArrayList<>();
        Set<Long> distinctReaders = new HashSet<>();
        try {
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId);
            int edgesReceived = 0;
            int reportedTotalCount = -1;
            String cursor = null;
            boolean hasNextPage = true;
            boolean internal = false;
            int pageCount = 0;
            int retryAttempt = 0;

            while (hasNextPage) {
                pageCount++;
                if (pageCount >= MAX_PAGINATION_PAGES) {
                    log.warn(
                            "Reached maximum pagination limit for collaborators: repoName={}, limit={}",
                            safeNameWithOwner,
                            MAX_PAGINATION_PAGES);
                    return stopped(
                            grant, CollaboratorListing.Outcome.INCOMPLETE, fetched, safeNameWithOwner, "pageLimit");
                }

                final String currentCursor = cursor;
                final int currentPage = pageCount;

                ClientGraphQlResponse graphQlResponse = ScmGraphQlRead.execute(
                        Mono.defer(() -> client.documentName(GET_COLLABORATORS_DOCUMENT)
                                        .variable("owner", owner)
                                        .variable("name", name)
                                        .variable(
                                                "first",
                                                adaptPageSize(
                                                        LARGE_PAGE_SIZE,
                                                        graphQlClientProvider.getRateLimitRemaining(scopeId)))
                                        .variable("after", currentCursor)
                                        .execute())
                                .retryWhen(Retry.backoff(TRANSPORT_MAX_RETRIES, TRANSPORT_INITIAL_BACKOFF)
                                        .maxBackoff(TRANSPORT_MAX_BACKOFF)
                                        .jitter(JITTER_FACTOR)
                                        .filter(ScmTransportErrors::isTransportError)
                                        .doBeforeRetry(signal -> log.warn(
                                                "Retrying after transport error: context=collaboratorSync, repoName={}, page={}, attempt={}, error={}",
                                                safeNameWithOwner,
                                                currentPage,
                                                signal.totalRetries() + 1,
                                                signal.failure().getClass().getSimpleName()))),
                        syncProperties.graphqlTimeout());

                // A valid response can still carry field errors, such as a rate limit or a refused repository.
                if (graphQlResponse == null
                        || !graphQlResponse.isValid()
                        || !graphQlResponse.getErrors().isEmpty()) {
                    ClassificationResult classification = graphQlSyncHelper.classifyGraphQlErrors(graphQlResponse);
                    if (classification != null
                            && graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                                    classification,
                                    retryAttempt,
                                    MAX_RETRY_ATTEMPTS,
                                    "collaborator sync",
                                    "repoName",
                                    safeNameWithOwner,
                                    log))) {
                        retryAttempt++;
                        continue;
                    }
                    if (classification != null && classification.category() == Category.RATE_LIMITED) {
                        return stopped(
                                grant,
                                CollaboratorListing.Outcome.RATE_LIMITED,
                                fetched,
                                safeNameWithOwner,
                                "rateLimited");
                    }
                    if (classification != null
                            && (classification.category() == Category.NOT_FOUND
                                    || classification.category() == Category.AUTH_ERROR)
                            && graphQlResponse != null
                            && graphQlResponse.field("repository").getValue() == null
                            && GitHubGraphQlErrorUtils.isRepositoryAccessRefusal(graphQlResponse)) {
                        return stopped(
                                grant,
                                CollaboratorListing.Outcome.REPOSITORY_MISSING,
                                fetched,
                                safeNameWithOwner,
                                "repositoryRefused");
                    }
                    log.warn(
                            "Received invalid GraphQL response: repoName={}, errors={}",
                            safeNameWithOwner,
                            graphQlResponse != null ? graphQlResponse.getErrors() : "null");
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.INCOMPLETE,
                            fetched,
                            safeNameWithOwner,
                            "invalidResponse");
                }

                graphQlClientProvider.trackRateLimit(scopeId, graphQlResponse);
                if (graphQlResponse.field("repository").getValue() == null) {
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.REPOSITORY_MISSING,
                            fetched,
                            safeNameWithOwner,
                            "repositoryMissing");
                }
                // A rename or transfer can put another repository behind the name between two pages.
                Object pageRepositoryId =
                        graphQlResponse.field("repository.databaseId").getValue();
                if (!(pageRepositoryId instanceof Number number)
                        || number.longValue() != expectedNativeId
                        || number.longValue() != repository.getNativeId()) {
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.INCOMPLETE,
                            List.of(),
                            safeNameWithOwner,
                            "anotherRepository");
                }
                // Internal repositories still need a complete collaborator mirror, but it omits enterprise readers.
                Object visibility =
                        graphQlResponse.field("repository.visibility").getValue();
                if ("INTERNAL".equals(visibility)) internal = true;
                else if (!"PRIVATE".equals(visibility) && !"PUBLIC".equals(visibility))
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.INCOMPLETE,
                            fetched,
                            safeNameWithOwner,
                            "unknownVisibility");
                // The generated model reads a missing count or page flag as zero or false; only a present one counts.
                Object totalCountValue = graphQlResponse
                        .field("repository.collaborators.totalCount")
                        .getValue();
                Object hasNextPageValue = graphQlResponse
                        .field("repository.collaborators.pageInfo.hasNextPage")
                        .getValue();
                GHRepositoryCollaboratorConnection response = graphQlResponse
                        .field("repository.collaborators")
                        .toEntity(GHRepositoryCollaboratorConnection.class);
                if (response == null
                        || response.getEdges() == null
                        || !(totalCountValue instanceof Number totalCount)
                        || !(hasNextPageValue instanceof Boolean pageHasNext)) {
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.INCOMPLETE,
                            fetched,
                            safeNameWithOwner,
                            "missingPageFields");
                }
                if (reportedTotalCount < 0) {
                    reportedTotalCount = totalCount.intValue();
                } else if (reportedTotalCount != totalCount.intValue()) {
                    return stopped(
                            grant, CollaboratorListing.Outcome.INCOMPLETE, fetched, safeNameWithOwner, "countChanged");
                }
                edgesReceived += response.getEdges().size();

                boolean everyEdgeNamesAUser = true;
                for (GHRepositoryCollaboratorEdge edge : response.getEdges()) {
                    GitHubUserDTO userDTO = GitHubUserDTO.fromUser(edge.getNode());
                    if (userDTO == null || userDTO.databaseId() == null) {
                        everyEdgeNamesAUser = false;
                        continue;
                    }
                    fetched.add(new ListedCollaborator(userDTO, parsePermission(edge.getPermission())));
                    distinctReaders.add(userDTO.databaseId());
                }
                if (!everyEdgeNamesAUser) {
                    return stopped(
                            grant,
                            CollaboratorListing.Outcome.INCOMPLETE,
                            fetched,
                            safeNameWithOwner,
                            "edgeWithoutUser");
                }

                String endCursor = response.getPageInfo() == null
                        ? null
                        : response.getPageInfo().getEndCursor();
                if (pageHasNext && (endCursor == null || endCursor.equals(cursor))) {
                    return stopped(
                            grant, CollaboratorListing.Outcome.INCOMPLETE, fetched, safeNameWithOwner, "cursorStalled");
                }
                hasNextPage = pageHasNext;
                cursor = endCursor;
                retryAttempt = 0;

                if (hasNextPage
                        && graphQlClientProvider.isRateLimitCritical(scopeId)
                        && !graphQlSyncHelper.waitForRateLimitIfNeeded(
                                scopeId, "collaborator sync", "repoName", safeNameWithOwner, log)) {
                    return stopped(
                            grant, CollaboratorListing.Outcome.RATE_LIMITED, fetched, safeNameWithOwner, "rateLimited");
                }
            }

            GraphQlConnectionOverflowDetector.checkPaginated(
                    "collaborators", edgesReceived, reportedTotalCount, false, safeNameWithOwner);
            // A user listed twice hides a user not listed at all, so the distinct users must match the count.
            if (edgesReceived != reportedTotalCount || distinctReaders.size() != reportedTotalCount) {
                return stopped(
                        grant, CollaboratorListing.Outcome.INCOMPLETE, fetched, safeNameWithOwner, "countMismatch");
            }
            return new CollaboratorListing(
                    grant,
                    internal ? CollaboratorListing.Outcome.NOT_LISTABLE : CollaboratorListing.Outcome.COMPLETE,
                    fetched,
                    listedFrom,
                    repository.getReadersGeneration());
        } catch (InstallationNotFoundException e) {
            // Re-throw to abort the entire sync operation
            observations.readersUnlisted(repositoryId);
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
            graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                    classification,
                    MAX_RETRY_ATTEMPTS,
                    MAX_RETRY_ATTEMPTS,
                    "collaborator sync",
                    "repoName",
                    safeNameWithOwner,
                    log));
            return stopped(
                    grant,
                    classification.category() == Category.RATE_LIMITED
                            ? CollaboratorListing.Outcome.RATE_LIMITED
                            : CollaboratorListing.Outcome.INCOMPLETE,
                    fetched,
                    safeNameWithOwner,
                    "exception");
        }
    }

    private static CollaboratorListing stopped(
            SourceGrant grant,
            CollaboratorListing.Outcome outcome,
            List<ListedCollaborator> fetched,
            String safeNameWithOwner,
            String reason) {
        log.warn(
                "Stopped collaborator listing: outcome={}, reason={}, repoName={}, listed={}",
                outcome,
                reason,
                safeNameWithOwner,
                fetched.size());
        return CollaboratorListing.stopped(grant, outcome, fetched);
    }

    /**
     * Only a complete listing replaces the shared mirror. Internal repositories also have a complete collaborator
     * list, even though it cannot prove the full set of enterprise readers for a workspace.
     */
    public int storeCollaborators(Long repositoryId, CollaboratorListing listing) {
        if (listing.outcome() != CollaboratorListing.Outcome.COMPLETE
                && listing.outcome() != CollaboratorListing.Outcome.NOT_LISTABLE) {
            sourceWrites.write(listing.grant(), () -> {
                observations.readersUnlisted(repositoryId);
                return null;
            });
            return 0;
        }
        // A database failure propagates, so the caller's transient-failure retry gets a fresh transaction.
        Instant listedFrom = Objects.requireNonNull(listing.listedFrom());
        CollaboratorWrite written = sourceWrites.write(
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
