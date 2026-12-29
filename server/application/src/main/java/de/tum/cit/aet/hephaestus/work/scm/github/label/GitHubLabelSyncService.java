package de.tum.cit.aet.hephaestus.work.scm.github.label;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRepositoryNameParser.RepositoryOwnerAndName;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlPaginationHelper;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlPaginationHelper.PaginationRequest;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlPaginationHelper.PaginationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabelConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Service for synchronizing GitHub labels via GraphQL API.
 * <p>
 * This service fetches labels via GraphQL and delegates to {@link GitHubLabelProcessor}
 * for persistence, ensuring a single source of truth for label processing logic.
 * <p>
 * Uses {@link GraphQlPaginationHelper} for paginated GraphQL queries.
 */
@Service
public class GitHubLabelSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubLabelSyncService.class);
    private static final String GET_LABELS_DOCUMENT = "GetRepositoryLabels";

    private final RepositoryRepository repositoryRepository;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubLabelProcessor labelProcessor;
    private final SourceWrites sourceWrites;
    private final LabelRepository labelRepository;
    private final GitHubSyncProperties syncProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GraphQlPaginationHelper paginationHelper;

    public GitHubLabelSyncService(
            RepositoryRepository repositoryRepository,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubLabelProcessor labelProcessor,
            SourceWrites sourceWrites,
            LabelRepository labelRepository,
            GitHubSyncProperties syncProperties,
            GitHubExceptionClassifier exceptionClassifier,
            GraphQlPaginationHelper paginationHelper) {
        this.repositoryRepository = repositoryRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.labelProcessor = labelProcessor;
        this.sourceWrites = sourceWrites;
        this.labelRepository = labelRepository;
        this.syncProperties = syncProperties;
        this.exceptionClassifier = exceptionClassifier;
        this.paginationHelper = paginationHelper;
    }

    /**
     * Synchronizes all labels for a repository using GraphQL.
     *
     * @param scopeId  the scope ID for authentication
     * @param repositoryId the repository ID to sync labels for
     * @return number of labels synced
     */
    public int syncLabelsForRepository(Long scopeId, Long repositoryId) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            log.debug("Skipped label sync: reason=repositoryNotFound, repoId={}", repositoryId);
            return 0;
        }

        String safeNameWithOwner = sanitizeForLog(repository.getNameWithOwner());
        Optional<RepositoryOwnerAndName> parsedName = GitHubRepositoryNameParser.parse(repository.getNameWithOwner());
        if (parsedName.isEmpty()) {
            log.warn("Skipped label sync: reason=invalidRepoNameFormat, repoName={}", safeNameWithOwner);
            return 0;
        }
        String owner = parsedName.get().owner();
        String name = parsedName.get().name();

        try {
            SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
            HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, syncProperties.graphqlTimeout());
            List<GitHubLabelDTO> fetched = new ArrayList<>();
            PaginationResult result = paginationHelper.paginate(PaginationRequest.<GHLabelConnection>builder()
                    .client(client)
                    .scopeId(scopeId)
                    .documentName(GET_LABELS_DOCUMENT)
                    .variables(Map.of("owner", owner, "name", name, "first", LARGE_PAGE_SIZE))
                    .connectionFieldPath("repository.labels")
                    .listedOwner("repository.databaseId", repository.getNativeId())
                    .connectionType(GHLabelConnection.class)
                    .pageInfoExtractor(GHLabelConnection::getPageInfo)
                    .pageProcessorWhile(connection -> {
                        if (connection.getNodes() == null) {
                            return false; // Stop pagination
                        }
                        for (var graphQlLabel : connection.getNodes()) {
                            fetched.add(convertToDTO(graphQlLabel));
                        }
                        return true; // Continue to next page
                    })
                    .contextDescription("labels for " + safeNameWithOwner)
                    .build());

            // Stale labels are removed only after a complete listing: an aborted one (rate limit, error, another
            // repository on the name) would delete labels that still exist.
            if (!result.isComplete()) {
                log.warn(
                        "Skipped stale label removal: reason=incompleteSync, repoName={}, pagesProcessed={}",
                        safeNameWithOwner,
                        result.pagesProcessed());
            }
            // Each label commits in its own transaction (GitHubLabelProcessor#process), after GitHub has answered.
            LabelWrite written = writeLabels(grant, repositoryId, fetched, result.isComplete());

            log.info(
                    "Completed label sync: repoName={}, labelCount={}, removedCount={}, pagesProcessed={}, completed={}, scopeId={}",
                    safeNameWithOwner,
                    written.synced(),
                    written.removed(),
                    result.pagesProcessed(),
                    result.isComplete(),
                    scopeId);
            return written.synced();
        } catch (InstallationNotFoundException | ConnectionEndedException | SyncRunLostException e) {
            // Re-throw to abort the entire sync operation
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
            switch (classification.category()) {
                case RATE_LIMITED ->
                    log.warn(
                            "Rate limited during label sync: repoName={}, scopeId={}, message={}",
                            safeNameWithOwner,
                            scopeId,
                            classification.message());
                case NOT_FOUND ->
                    log.warn(
                            "Resource not found during label sync: repoName={}, scopeId={}, message={}",
                            safeNameWithOwner,
                            scopeId,
                            classification.message());
                case AUTH_ERROR, FORBIDDEN -> {
                    log.error(
                            "Authentication error during label sync: repoName={}, scopeId={}, message={}",
                            safeNameWithOwner,
                            scopeId,
                            classification.message());
                    throw e;
                }
                case RETRYABLE, UNAVAILABLE ->
                    log.warn(
                            "Retryable error during label sync: repoName={}, scopeId={}, message={}",
                            safeNameWithOwner,
                            scopeId,
                            classification.message());
                default ->
                    log.error(
                            "Unexpected error during label sync: repoName={}, scopeId={}, message={}",
                            safeNameWithOwner,
                            scopeId,
                            classification.message(),
                            e);
            }
            exceptionClassifier.recordFailure(classification.category());
            return 0;
        }
    }

    private record LabelWrite(int synced, int removed) {}

    /** Stores the labels that GitHub listed, and removes the stale ones if the listing is complete. */
    private LabelWrite writeLabels(
            SourceGrant grant, Long repositoryId, List<GitHubLabelDTO> fetched, boolean complete) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            return new LabelWrite(0, 0);
        }
        ProcessingContext context =
                ProcessingContext.forSync(grant.workspaceId(), repository, IdentityProviderType.GITHUB);
        Set<String> syncedNames = new HashSet<>();
        int synced = 0;
        for (GitHubLabelDTO dto : fetched) {
            Label label = sourceWrites.writeWithRetry(grant, () -> labelProcessor.process(dto, repository, context));
            if (label != null) {
                synced++;
                syncedNames.add(label.getName());
            }
        }
        int removed = complete ? removeStaleLabels(grant, repositoryId, syncedNames, context) : 0;
        return new LabelWrite(synced, removed);
    }

    /**
     * Removes labels from the local database that no longer exist on GitHub.
     * <p>
     * IMPORTANT: Uses {@link GitHubLabelProcessor#delete} to properly clean up
     * bidirectional relationships (issue-label associations) before deletion.
     * Direct repository.delete() would leave orphaned references in join tables.
     *
     * @param grant the connection that authorized the listing
     * @param repositoryId the repository ID
     * @param syncedNames the set of label names that were synced from GitHub
     * @param context processing context for domain events
     * @return number of stale labels removed
     */
    private int removeStaleLabels(
            SourceGrant grant, Long repositoryId, Set<String> syncedNames, ProcessingContext context) {
        List<Label> existingLabels = labelRepository.findAllByRepository_Id(repositoryId);
        int removedCount = 0;

        for (Label existingLabel : existingLabels) {
            // If label name was not in the sync results, it's stale
            if (!syncedNames.contains(existingLabel.getName())) {
                // Use processor.delete() to properly clear issue relationships before deletion
                sourceWrites.writeWithRetry(grant, () -> {
                    labelProcessor.delete(existingLabel.getId(), context);
                    return null;
                });
                removedCount++;
                log.debug(
                        "Removed stale label: labelName={}, repoId={}",
                        sanitizeForLog(existingLabel.getName()),
                        repositoryId);
            }
        }

        return removedCount;
    }

    /**
     * Converts a GraphQL GHLabel to a GitHubLabelDTO.
     * Note: GraphQL doesn't expose databaseId for labels, so id will be null.
     * The processor handles this by using name-based lookup as fallback.
     */
    private GitHubLabelDTO convertToDTO(GHLabel graphQlLabel) {
        return Objects.requireNonNull(GitHubLabelDTO.fromLabel(graphQlLabel));
    }
}
