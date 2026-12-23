package de.tum.cit.aet.hephaestus.work.scm.github.organization;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.JITTER_FACTOR;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_INITIAL_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_BACKOFF;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.TRANSPORT_MAX_RETRIES;
import static de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncConstants.adaptPageSize;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmTransportErrors;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator.GraphQlClassificationContext;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GraphQlConnectionOverflowDetector;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubListedPage;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHOrganization;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHOrganizationMemberConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHOrganizationMemberEdge;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHOrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.work.scm.github.organization.dto.GitHubOrganizationEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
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
 * Service for synchronizing GitHub organizations via GraphQL API.
 * <p>
 * This service fetches organization data via GraphQL and delegates to
 * {@link GitHubOrganizationProcessor} for persistence, ensuring a single source of truth
 * for organization processing logic.
 * <p>
 * It also handles synchronization of organization memberships by upserting
 * membership records for each member returned by the GraphQL query.
 */
@Service
public class GitHubOrganizationSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubOrganizationSyncService.class);
    private static final String GET_ORGANIZATION_DOCUMENT = "GetOrganization";
    private static final String GET_ORGANIZATION_MEMBERS_DOCUMENT = "GetOrganizationMembers";
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubGraphQlClientProvider graphQlClientProvider;
    private final GitHubOrganizationProcessor organizationProcessor;
    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final GitHubSyncProperties syncProperties;
    private final GitHubExceptionClassifier exceptionClassifier;
    private final GitHubGraphQlSyncCoordinator graphQlSyncHelper;
    private final IdentityProviderLookup identityProviders;
    private final SourceWrites sourceWrites;
    private static final int MAX_RETRY_ATTEMPTS = 3;

    public GitHubOrganizationSyncService(
            GitHubGraphQlClientProvider graphQlClientProvider,
            GitHubOrganizationProcessor organizationProcessor,
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            OrganizationMembershipRepository organizationMembershipRepository,
            GitHubSyncProperties syncProperties,
            GitHubExceptionClassifier exceptionClassifier,
            GitHubGraphQlSyncCoordinator graphQlSyncHelper,
            IdentityProviderLookup identityProviders,
            SourceWrites sourceWrites) {
        this.graphQlClientProvider = graphQlClientProvider;
        this.organizationProcessor = organizationProcessor;
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.syncProperties = syncProperties;
        this.exceptionClassifier = exceptionClassifier;
        this.graphQlSyncHelper = graphQlSyncHelper;
        this.identityProviders = identityProviders;
        this.sourceWrites = sourceWrites;
    }

    /**
     * Synchronizes an organization by login using GraphQL.
     * <p>
     * This method fetches the organization details from GitHub's GraphQL API,
     * processes it using {@link GitHubOrganizationProcessor}, and also synchronizes
     * organization memberships.
     *
     * @param scopeId        the scope ID for authentication
     * @param organizationLogin  the GitHub organization login to sync
     * @return the synchronized Organization entity, or null if sync failed
     */
    public @Nullable Organization syncOrganization(Long scopeId, @Nullable String organizationLogin) {
        if (organizationLogin == null || organizationLogin.isBlank()) {
            log.warn("Skipped organization sync: reason=missingLogin, scopeId={}", scopeId);
            return null;
        }
        String logScopeId = scopeId.toString();

        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITHUB);
        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId);

        try {
            ClientGraphQlResponse graphQlResponse = ScmGraphQlRead.execute(
                    Mono.defer(() -> client.documentName(GET_ORGANIZATION_DOCUMENT)
                                    .variable("login", organizationLogin)
                                    .execute())
                            .retryWhen(Retry.backoff(TRANSPORT_MAX_RETRIES, TRANSPORT_INITIAL_BACKOFF)
                                    .maxBackoff(TRANSPORT_MAX_BACKOFF)
                                    .jitter(JITTER_FACTOR)
                                    .filter(ScmTransportErrors::isTransportError)
                                    .doBeforeRetry(signal -> log.warn(
                                            "Retrying after transport error: context=organizationSync, scopeId={}, attempt={}, error={}",
                                            logScopeId,
                                            signal.totalRetries() + 1,
                                            signal.failure().getClass().getSimpleName()))),
                    syncProperties.graphqlTimeout());

            if (graphQlResponse == null || !graphQlResponse.isValid()) {
                ClassificationResult classification = graphQlSyncHelper.classifyGraphQlErrors(graphQlResponse);
                if (classification != null) {
                    if (graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                            classification, 0, MAX_RETRY_ATTEMPTS, "organization sync", "scopeId", logScopeId, log))) {
                        return syncOrganization(scopeId, organizationLogin);
                    }
                    return null;
                }
                log.warn(
                        "Received invalid GraphQL response: scopeId={}, errorCount={}",
                        logScopeId,
                        graphQlResponse != null ? graphQlResponse.getErrors().size() : 0);
                return null;
            }

            // Track rate limit from response
            graphQlClientProvider.trackRateLimit(scopeId, graphQlResponse);

            // Check if we should pause due to rate limiting
            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncHelper.waitForRateLimitIfNeeded(
                        scopeId, "organization sync", "scopeId", logScopeId, log)) {
                    return null;
                }
            }

            GHOrganization graphQlOrg = graphQlResponse.field("organization").toEntity(GHOrganization.class);

            if (graphQlOrg == null) {
                log.warn("Skipped organization sync: reason=notFound, scopeId={}", logScopeId);
                return null;
            }

            // Resolve GitHub provider ID
            Long providerId = identityProviders
                    .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                    .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));

            // Convert GraphQL response to DTO and process
            GitHubOrganizationEventDTO.GitHubOrganizationDTO dto = convertToDTO(graphQlOrg);
            Organization organization = sourceWrites.write(grant, () -> organizationProcessor.process(dto, providerId));

            if (organization != null) {
                // Sync organization memberships with full pagination
                int membersSynced = syncOrganizationMemberships(
                        client,
                        organization,
                        graphQlOrg,
                        GitHubListedPage.statesItsEnd(graphQlResponse, "organization.membersWithRole"),
                        grant);

                // Mark sync timestamp - organization is managed entity, will be persisted at commit
                organization.setLastSyncAt(Instant.now());

                log.info(
                        "Synced organization: orgId={}, organizationId={}, memberCount={}",
                        organization.getNativeId(),
                        organization.getId(),
                        membersSynced);
            }

            return organization;
        } catch (InstallationNotFoundException | ConnectionEndedException e) {
            // Re-throw to abort the entire sync operation
            throw e;
        } catch (Exception e) {
            ClassificationResult classification = exceptionClassifier.classifyWithDetails(e);
            if (!graphQlSyncHelper.handleGraphQlClassification(new GraphQlClassificationContext(
                    classification, 0, MAX_RETRY_ATTEMPTS, "organization sync", "scopeId", logScopeId, log))) {
                return null;
            }
            return null;
        }
    }

    /**
     * Synchronizes organization memberships from the GraphQL response with full pagination.
     * <p>
     * For each member in the organization's membersWithRole connection, this method
     * ensures the user exists and upserts an OrganizationMembership record.
     * If there are more than 100 members, it paginates through all pages.
     *
     * @param client       the GraphQL client for pagination requests
     * @param organization the Organization entity
     * @param graphQlOrg   the GraphQL organization object containing initial members
     * @param firstPageStatesItsEnd whether the initial members say if more pages follow
     * @param grant        the connection that authorized the read
     * @return the number of members synced
     */
    private int syncOrganizationMemberships(
            HttpGraphQlClient client,
            Organization organization,
            GHOrganization graphQlOrg,
            boolean firstPageStatesItsEnd,
            SourceGrant grant) {
        long scopeId = grant.workspaceId();
        var membersConnection = graphQlOrg.getMembersWithRole();
        if (membersConnection == null || membersConnection.getEdges() == null) {
            log.debug(
                    "No members found for organization: orgId={}, organizationId={}",
                    organization.getNativeId(),
                    organization.getId());
            return 0;
        }

        // Collect all members with pagination, using a Set to track seen user IDs for deduplication
        List<GHOrganizationMemberEdge> allMembers = new ArrayList<>(membersConnection.getEdges());
        // Raw edges received across all pages; allMembers is post-dedup, so it would under-count and
        // could mask a real truncation — the completeness check must compare the raw count.
        int membersReceived = membersConnection.getEdges().size();
        Set<Long> seenUserDatabaseIds = new HashSet<>();
        for (GHOrganizationMemberEdge edge : membersConnection.getEdges()) {
            if (edge != null && edge.getNode() != null && edge.getNode().getDatabaseId() != null) {
                seenUserDatabaseIds.add(edge.getNode().getDatabaseId().longValue());
            }
        }

        GHPageInfo pageInfo = membersConnection.getPageInfo();
        boolean endStated = firstPageStatesItsEnd;
        String cursor = pageInfo != null ? pageInfo.getEndCursor() : null;
        int pageCount = 0;
        int latestTotalCount = membersConnection.getTotalCount();
        int retryAttempt = 0;

        // Paginate through all remaining members if there are more pages
        while (pageInfo != null && Boolean.TRUE.equals(pageInfo.getHasNextPage())) {
            // Safety check: if cursor is null but hasNextPage is true, we have a problem
            // This would cause re-fetching from the beginning, leading to duplicates
            if (cursor == null) {
                log.warn(
                        "Missing pagination cursor while hasNextPage=true: organizationId={}, pageCount={}. "
                                + "This indicates a bug - check that GetOrganization.graphql includes endCursor in pageInfo.",
                        organization.getId(),
                        pageCount);
                break;
            }
            pageCount++;
            if (pageCount >= MAX_PAGINATION_PAGES) {
                log.warn(
                        "Reached maximum pagination limit for organization members: organizationId={}, limit={}",
                        organization.getId(),
                        MAX_PAGINATION_PAGES);
                break;
            }

            final String currentCursor = cursor;
            final int currentPage = pageCount;

            ClientGraphQlResponse graphQlResponse = ScmGraphQlRead.execute(
                    Mono.defer(() -> client.documentName(GET_ORGANIZATION_MEMBERS_DOCUMENT)
                                    .variable("login", organization.getLogin())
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
                                            "Retrying after transport error: context=orgMembersSync, organizationId={}, page={}, attempt={}, error={}",
                                            organization.getId(),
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
                            "organization members sync",
                            "orgLogin",
                            Objects.requireNonNullElse(sanitizeForLog(organization.getLogin()), "unknown"),
                            log))) {
                        retryAttempt++;
                        continue;
                    }
                    break;
                }
                log.warn(
                        "Received invalid GraphQL response for members: organizationId={}, errorCount={}",
                        organization.getId(),
                        graphQlResponse != null ? graphQlResponse.getErrors().size() : 0);
                break;
            }

            // Track rate limit from response
            graphQlClientProvider.trackRateLimit(scopeId, graphQlResponse);

            // Check if we should pause due to rate limiting
            if (graphQlClientProvider.isRateLimitCritical(scopeId)) {
                if (!graphQlSyncHelper.waitForRateLimitIfNeeded(
                        scopeId,
                        "organization members sync",
                        "orgLogin",
                        Objects.requireNonNullElse(sanitizeForLog(organization.getLogin()), "unknown"),
                        log)) {
                    break;
                }
            }

            if (!GitHubListedPage.belongsTo(graphQlResponse, "organization.databaseId", organization.getNativeId())) {
                log.warn(
                        "Stopped organization member listing: reason=organizationIdNotConfirmed, organizationId={}, page={}",
                        organization.getId(),
                        pageCount);
                break;
            }

            GHOrganizationMemberConnection nextPage = graphQlResponse
                    .field("organization.membersWithRole")
                    .toEntity(GHOrganizationMemberConnection.class);

            if (nextPage == null || nextPage.getEdges() == null) {
                break;
            }

            membersReceived += nextPage.getEdges().size();

            // Add only members we haven't seen yet (deduplication safety)
            for (GHOrganizationMemberEdge edge : nextPage.getEdges()) {
                if (edge != null && edge.getNode() != null && edge.getNode().getDatabaseId() != null) {
                    Long databaseId = edge.getNode().getDatabaseId().longValue();
                    if (seenUserDatabaseIds.add(databaseId)) {
                        allMembers.add(edge);
                    }
                }
            }

            // Track latest totalCount from pagination (may change if members join/leave during sync)
            latestTotalCount = nextPage.getTotalCount();

            pageInfo = nextPage.getPageInfo();
            endStated = GitHubListedPage.statesItsEnd(graphQlResponse, "organization.membersWithRole");
            cursor = pageInfo != null ? pageInfo.getEndCursor() : null;
            retryAttempt = 0;
        }

        // Only a page that says it is the last one ends a complete list.
        boolean syncCompletedNormally =
                endStated && pageInfo != null && !Boolean.TRUE.equals(pageInfo.getHasNextPage());

        // Raw edges received vs members.totalCount (allMembers is post-dedup).
        if (latestTotalCount >= 0) {
            GraphQlConnectionOverflowDetector.checkPaginated(
                    "members",
                    membersReceived,
                    latestTotalCount,
                    !syncCompletedNormally,
                    "orgLogin=" + Objects.requireNonNullElse(sanitizeForLog(organization.getLogin()), "unknown"));
        }

        log.debug(
                "Fetched organization members: orgId={}, organizationId={}, fetchedCount={}, totalCount={}, pages={}, complete={}",
                organization.getNativeId(),
                organization.getId(),
                allMembers.size(),
                latestTotalCount,
                pageCount + 1,
                syncCompletedNormally);

        Set<Long> syncedUserIds = new HashSet<>();
        int memberCount = 0;

        for (GHOrganizationMemberEdge edge : allMembers) {
            if (edge == null || edge.getNode() == null) {
                continue;
            }

            var graphQlUser = edge.getNode();
            if (graphQlUser.getDatabaseId() == null) {
                continue;
            }

            // Convert GraphQL User to GitHubUserDTO and ensure user exists
            GitHubUserDTO userDTO = convertUserToDTO(graphQlUser);
            long providerId = organization.getProviderId();
            long databaseId = Objects.requireNonNull(userDTO.getDatabaseId());
            OrganizationMemberRole role = mapRole(edge.getRole());
            Long keptUserId = sourceWrites.writeWithRetry(
                    grant, () -> storeMembership(organization.getId(), userDTO, providerId, databaseId, role));
            if (keptUserId == null) {
                continue;
            }
            syncedUserIds.add(keptUserId);
            memberCount++;
            log.debug(
                    "Synced organization membership: orgId={}, userId={}, role={}",
                    organization.getNativeId(),
                    keptUserId,
                    role);
        }

        // CRITICAL: Only remove stale memberships if sync completed fully.
        // If sync was aborted (rate limit, error, pagination limit), we don't have
        // the complete list and would incorrectly delete valid memberships.
        if (syncCompletedNormally) {
            sourceWrites.write(grant, () -> {
                removeStaleMemberships(organization, syncedUserIds);
                return null;
            });
        } else {
            log.warn(
                    "Skipped stale membership removal: reason=incompleteSync, organizationId={}, pagesProcessed={}",
                    organization.getId(),
                    pageCount + 1);
        }

        return memberCount;
    }

    /**
     * Stores one listed member and returns the person's id, or null when no membership is kept. An erased person is
     * resolved and excluded: no relation, and stale removal deletes a stored one. The check runs in the transaction that
     * writes, so it wakes the restricted-identity sweep after the row commits. A row the database refused for an erasure
     * is not kept (#6185).
     */
    private @Nullable Long storeMembership(
            Long organizationId, GitHubUserDTO member, long providerId, long databaseId, OrganizationMemberRole role) {
        User user = userProcessor.ensureExists(member, providerId);
        if (user == null || erased.erased(providerId, databaseId)) {
            return null;
        }
        Long userId = user.getId();
        return organizationMembershipRepository.upsertMembership(organizationId, userId, role) > 0 ? userId : null;
    }

    /**
     * Removes organization memberships for users who are no longer members.
     *
     * @param organization   the Organization entity
     * @param syncedUserIds  the set of user IDs that are still members
     */
    private void removeStaleMemberships(Organization organization, Set<Long> syncedUserIds) {
        List<Long> existingUserIds = organizationMembershipRepository.findUserIdsByOrganizationId(organization.getId());

        Set<Long> staleUserIds = new HashSet<>(existingUserIds);
        staleUserIds.removeAll(syncedUserIds);

        if (!staleUserIds.isEmpty()) {
            organizationMembershipRepository.deleteByOrganizationIdAndUserIdIn(organization.getId(), staleUserIds);
            log.debug(
                    "Removed stale organization memberships: orgId={}, organizationId={}, removedCount={}",
                    organization.getNativeId(),
                    organization.getId(),
                    staleUserIds.size());
        }
    }

    /**
     * Converts a GraphQL Organization to a GitHubOrganizationDTO.
     *
     * @param graphQlOrg the GraphQL organization object
     * @return the DTO for use with GitHubOrganizationProcessor
     */
    private GitHubOrganizationEventDTO.GitHubOrganizationDTO convertToDTO(GHOrganization graphQlOrg) {
        Long databaseId =
                graphQlOrg.getDatabaseId() != null ? graphQlOrg.getDatabaseId().longValue() : null;

        String avatarUrl =
                graphQlOrg.getAvatarUrl() != null ? graphQlOrg.getAvatarUrl().toString() : null;

        String htmlUrl = graphQlOrg.getUrl() != null ? graphQlOrg.getUrl().toString() : null;

        Instant createdAt =
                graphQlOrg.getCreatedAt() != null ? graphQlOrg.getCreatedAt().toInstant() : null;

        Instant updatedAt =
                graphQlOrg.getUpdatedAt() != null ? graphQlOrg.getUpdatedAt().toInstant() : null;

        return new GitHubOrganizationEventDTO.GitHubOrganizationDTO(
                databaseId,
                graphQlOrg.getId(),
                graphQlOrg.getLogin(),
                graphQlOrg.getDescription(),
                avatarUrl,
                htmlUrl,
                createdAt,
                updatedAt);
    }

    /**
     * Converts a GraphQL User to a GitHubUserDTO.
     *
     * @param graphQlUser the GraphQL user object
     * @return the DTO for use with GitHubUserProcessor
     */
    private GitHubUserDTO convertUserToDTO(GHUser graphQlUser) {
        Long databaseId = graphQlUser.getDatabaseId() != null
                ? graphQlUser.getDatabaseId().longValue()
                : null;

        String avatarUrl =
                graphQlUser.getAvatarUrl() != null ? graphQlUser.getAvatarUrl().toString() : null;

        // Follow same pattern as GitHubUserDTO.fromUser(): null for 'id', databaseId for 'databaseId'
        // The 'id' field is only populated from REST webhook responses, not GraphQL
        return new GitHubUserDTO(
                null,
                databaseId,
                graphQlUser.getLogin(),
                avatarUrl,
                null, // htmlUrl - not fetched in the query
                graphQlUser.getName(),
                graphQlUser.getEmail());
    }

    /**
     * Maps GraphQL OrganizationMemberRole enum to our domain enum.
     * <p>
     * Uses if-else instead of switch expression to avoid anonymous class generation
     * that causes NoClassDefFoundError with Spring Boot DevTools hot reload.
     *
     * @param graphQlRole the GraphQL OrganizationMemberRole enum value
     * @return the domain OrganizationMemberRole, or MEMBER as default
     */
    private OrganizationMemberRole mapRole(GHOrganizationMemberRole graphQlRole) {
        if (graphQlRole == null) {
            return OrganizationMemberRole.MEMBER;
        }
        if (graphQlRole == GHOrganizationMemberRole.ADMIN) {
            return OrganizationMemberRole.ADMIN;
        }
        return OrganizationMemberRole.MEMBER;
    }
}
