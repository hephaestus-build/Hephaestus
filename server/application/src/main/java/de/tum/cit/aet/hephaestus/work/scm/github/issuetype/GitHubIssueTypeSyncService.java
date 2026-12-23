package de.tum.cit.aet.hephaestus.work.scm.github.issuetype;

import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.JITTER_FACTOR;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_INITIAL_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_RETRIES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmTransportErrors;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueType;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuetype.IssueTypeRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubListedPage;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueType;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueTypeColor;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueTypeConnection;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetProvider.SyncMetadata;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * Service for syncing GitHub Issue Types from the organization level via GraphQL.
 */
@Service
public class GitHubIssueTypeSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubIssueTypeSyncService.class);
    private static final String GET_ISSUE_TYPES_DOCUMENT = "GetOrganizationIssueTypes";

    private final IssueTypeRepository issueTypeRepository;
    private final OrganizationRepository organizationRepository;
    private final SyncTargetProvider syncTargetProvider;
    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubSyncProperties syncProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final SyncSchedulerProperties syncSchedulerProperties;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final SourceWrites sourceWrites;
    private static final int MAX_RETRY_ATTEMPTS = 3;

    public GitHubIssueTypeSyncService(
            IssueTypeRepository issueTypeRepository,
            OrganizationRepository organizationRepository,
            SyncTargetProvider syncTargetProvider,
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubSyncProperties syncProperties,
            GitHubExceptionClassifier exceptionClassifier,
            SyncSchedulerProperties syncSchedulerProperties,
            GitHubGraphQlSyncCoordinator graphQlSyncHelper,
            SourceWrites sourceWrites) {
        this.issueTypeRepository = issueTypeRepository;
        this.organizationRepository = organizationRepository;
        this.syncTargetProvider = syncTargetProvider;
        this.graphQlClientProvider = graphQlClientProvider;
        this.syncProperties = syncProperties;
        this.exceptionClassifier = exceptionClassifier;
        this.syncSchedulerProperties = syncSchedulerProperties;
        this.graphQlSyncHelper = graphQlSyncHelper;
        this.sourceWrites = sourceWrites;
    }

    /**
     * Sync all issue types for a scope from its GitHub organization.
     *
     * @param scopeId The scope to sync issue types for
     * @return Number of issue types synced, or -1 if skipped due to cooldown
     */
    public int syncIssueTypesForScope(Long scopeId) {
        Optional<SyncMetadata> metadataOpt = syncTargetProvider.getSyncMetadata(scopeId);
        if (metadataOpt.isEmpty()) {
            log.warn("Scope not found, cannot sync issue types: scopeId={}", scopeId);
            return 0;
        }

        SyncMetadata metadata = metadataOpt.get();
        String orgLogin = metadata.organizationLogin();
        if (orgLogin == null) {
            log.debug("Skipped issue type sync: reason=noOrganization, scopeId={}", scopeId);
            return 0;
        }
        String logScopeId = scopeId.toString();

        if (!metadata.needsIssueTypesSync(syncSchedulerProperties.cooldownMinutes())) {
            log.debug("Skipped issue type sync: reason=cooldownActive, scopeId={}", scopeId);
            return -1;
        }

        // Load organization from work.scm's repository
        Long organizationId = metadata.organizationId();
        if (organizationId == null) {
            log.warn("Organization metadata has no database ID: scopeId={}", logScopeId);
            return 0;
        }
        Organization organization =
                organizationRepository.findById(organizationId).orElse(null);
        if (organization == null) {
            log.warn("Organization not found in database: scopeId={}", logScopeId);
            return 0;
        }

        log.info("Starting issue type sync: scopeId={}", logScopeId);

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);

        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId);

        List<GHIssueType> fetched = new ArrayList<>();
        boolean complete;
        try {
            int reportedTotalCount = -1;
            String cursor = null;
            boolean hasNextPage = true;
            int pageCount = 0;
            int retryAttempt = 0;

            while (hasNextPage) {
                pageCount++;
                if (pageCount >= MAX_PAGINATION_PAGES) {
                    log.warn(
                            "Reached maximum pagination limit for issue type sync: scopeId={}, limit={}",
                            logScopeId,
                            MAX_PAGINATION_PAGES);
                    break;
                }

                final String currentCursor = cursor;
                final int currentPage = pageCount;

                ClientGraphQlResponse graphQlResponse = ScmGraphQlRead.execute(
                        Mono.defer(() -> client.documentName(GET_ISSUE_TYPES_DOCUMENT)
                                        .variable("login", orgLogin)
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
                                                "Retrying after transport error: context=issueTypeSync, scopeId={}, page={}, attempt={}, error={}",
                                                logScopeId,
                                                currentPage,
                                                signal.totalRetries() + 1,
                                                signal.failure().getClass().getSimpleName()))),
                        syncProperties.graphqlTimeout());

                if (graphQlResponse == null || !graphQlResponse.isValid()) {
                    ClassificationResult classification = graphQlSyncHelper.classifyGraphQlErrors(graphQlResponse);
                    if (classification != null) {
                        if (graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                                classification,
                                retryAttempt,
                                MAX_RETRY_ATTEMPTS,
                                "issue type sync",
                                "scopeId",
                                logScopeId,
                                log))) {
                            retryAttempt++;
                            continue;
                        }
                        break;
                    }
                    log.warn(
                            "Received invalid GraphQL response: scopeId={}, errorCount={}",
                            logScopeId,
                            graphQlResponse != null
                                    ? graphQlResponse.getErrors().size()
                                    : 0);
                    break;
                }

                // Track rate limit from response
                graphQlClientProvider.trackRateLimit(scopeId, graphQlResponse);

                // Check if we should pause due to rate limiting
                if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                    if (!graphQlSyncHelper.waitForRateLimitIfNeeded(
                            scopeId, "issue type sync", "scopeId", logScopeId, log)) {
                        break;
                    }
                }

                if (!GitHubListedPage.belongsTo(
                        graphQlResponse, "organization.databaseId", organization.getNativeId())) {
                    log.warn(
                            "Stopped issue type listing: reason=organizationIdNotConfirmed, scopeId={}, page={}",
                            logScopeId,
                            pageCount);
                    break;
                }

                GHIssueTypeConnection response =
                        graphQlResponse.field("organization.issueTypes").toEntity(GHIssueTypeConnection.class);

                if (response == null || response.getNodes() == null) {
                    break;
                }

                if (reportedTotalCount < 0) {
                    reportedTotalCount = response.getTotalCount();
                }

                fetched.addAll(response.getNodes());

                var pageInfo = response.getPageInfo();
                if (pageInfo == null || !GitHubListedPage.statesItsEnd(graphQlResponse, "organization.issueTypes")) {
                    // The page does not say that it is the last one, so the list is not known to be whole.
                    break;
                }
                hasNextPage = Boolean.TRUE.equals(pageInfo.getHasNextPage());
                cursor = pageInfo.getEndCursor();
                retryAttempt = 0;
            }

            if (reportedTotalCount >= 0) {
                GraphQlConnectionOverflowDetector.checkPaginated(
                        "issueTypes", fetched.size(), reportedTotalCount, hasNextPage, logScopeId);
            }

            complete = !hasNextPage;
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (InstallationNotFoundException e) {
            log.warn("Installation not found for scope {}, skipping issue type sync", scopeId);
            return 0;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
            if (!graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                    classification, 0, MAX_RETRY_ATTEMPTS, "issue type sync", "scopeId", logScopeId, log))) {
                return 0;
            }
            return 0;
        }

        // Deleted issue types are removed only after a complete listing: an aborted one would delete issue
        // types that still exist.
        if (!complete) {
            log.warn("Skipped deleted issue type removal: reason=incompleteSync, scopeId={}", logScopeId);
        }
        // A database failure propagates, so the caller's transient-failure retry gets a fresh transaction.
        Integer written = sourceWrites.write(grant, () -> writeIssueTypes(organizationId, fetched, complete));
        if (written == null) {
            log.warn("Organization not found in database: scopeId={}", logScopeId);
            return 0;
        }

        syncTargetProvider.updateScopeSyncTimestamp(scopeId, SyncTargetProvider.SyncType.ISSUE_TYPES, Instant.now());
        log.info("Completed issue type sync: scopeId={}, issueTypeCount={}", logScopeId, written);
        return written;
    }

    /**
     * Stores the issue types that GitHub listed, and removes the deleted ones if the listing is complete.
     *
     * @return the number stored, or {@code null} if the organization no longer exists
     */
    private @Nullable Integer writeIssueTypes(Long organizationId, List<GHIssueType> fetched, boolean complete) {
        Organization organization =
                organizationRepository.findById(organizationId).orElse(null);
        if (organization == null) {
            return null;
        }
        Set<String> syncedIds = new HashSet<>();
        for (GHIssueType graphQlType : fetched) {
            syncIssueType(graphQlType, organization);
            syncedIds.add(graphQlType.getId());
        }
        if (complete) {
            removeDeletedIssueTypes(organizationId, syncedIds);
        }
        return fetched.size();
    }

    private void removeDeletedIssueTypes(Long organizationId, Set<String> syncedIds) {
        if (syncedIds.isEmpty()) {
            return;
        }
        List<IssueType> existingTypes = issueTypeRepository.findAllByOrganizationId(organizationId);
        for (IssueType existingType : existingTypes) {
            if (!syncedIds.contains(existingType.getNativeId())) {
                issueTypeRepository.delete(existingType);
                log.debug("Removed deleted issue type: issueTypeName={}", existingType.getName());
            }
        }
    }

    private void syncIssueType(GHIssueType graphQlType, Organization organization) {
        String id = graphQlType.getId();

        IssueType issueType = issueTypeRepository
                .findByOrganizationIdAndNativeId(organization.getId(), id)
                .orElseGet(() -> {
                    IssueType newType = new IssueType();
                    newType.setNativeId(id);
                    return newType;
                });

        issueType.setName(graphQlType.getName());
        issueType.setDescription(graphQlType.getDescription());
        issueType.setColor(convertColor(graphQlType.getColor()));
        issueType.setEnabled(Boolean.TRUE.equals(graphQlType.getIsEnabled()));
        issueType.setOrganization(organization);

        // Mark sync timestamp
        issueType.setLastSyncAt(Instant.now());

        issueTypeRepository.save(issueType);
    }

    /**
     * Find or create an issue type from webhook payload data.
     */
    @Transactional
    public IssueType findOrCreateFromWebhook(
            String nodeId,
            String name,
            @Nullable String description,
            @Nullable String color,
            boolean isEnabled,
            Organization organization) {
        return issueTypeRepository
                .findByOrganizationIdAndNativeId(organization.getId(), nodeId)
                .orElseGet(() -> {
                    IssueType newType = new IssueType();
                    newType.setNativeId(nodeId);
                    newType.setName(name);
                    newType.setDescription(description);
                    newType.setColor(parseColor(color));
                    newType.setEnabled(isEnabled);
                    newType.setOrganization(organization);
                    return issueTypeRepository.save(newType);
                });
    }

    private IssueType.Color convertColor(GHIssueTypeColor graphQlColor) {
        if (graphQlColor == null) {
            return IssueType.Color.GRAY;
        }
        try {
            return IssueType.Color.valueOf(graphQlColor.name());
        } catch (IllegalArgumentException e) {
            log.warn("Unknown issue type color, using GRAY as fallback: color={}", graphQlColor);
            return IssueType.Color.GRAY;
        }
    }

    private IssueType.Color parseColor(@Nullable String colorString) {
        if (colorString == null || colorString.isBlank()) {
            return IssueType.Color.GRAY;
        }
        try {
            return IssueType.Color.valueOf(colorString.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            log.warn("Unknown issue type color, using GRAY as fallback: color={}", colorString);
            return IssueType.Color.GRAY;
        }
    }
}
