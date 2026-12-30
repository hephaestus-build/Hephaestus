package de.tum.cit.aet.hephaestus.work.integrations.github.organization;

import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Waiter;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Query;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Read;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHOrganization;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHOrganizationMemberEdge;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHOrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.work.integrations.github.organization.dto.GitHubOrganizationEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMemberRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ListRead;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Whole;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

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
    private static final ListQuery<GHOrganizationMemberEdge> MEMBERS =
            ListQuery.edges("GetOrganizationMembers", "organization.membersWithRole", GHOrganizationMemberEdge.class);
    private static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubOrganizationProcessor organizationProcessor;
    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final OrganizationMembershipRepository organizationMembershipRepository;
    private final IdentityProviderLookup identityProviders;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubOrganizationSyncService(
            GitHubOrganizationProcessor organizationProcessor,
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            OrganizationMembershipRepository organizationMembershipRepository,
            IdentityProviderLookup identityProviders,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.organizationProcessor = organizationProcessor;
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.organizationMembershipRepository = organizationMembershipRepository;
        this.identityProviders = identityProviders;
        this.sourceWrites = sourceWrites;
        this.reads = reads;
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
     * @return the organization, or null if sync failed
     */
    public @Nullable SyncedOrganization syncOrganization(Long scopeId, @Nullable String organizationLogin) {
        if (organizationLogin == null || organizationLogin.isBlank()) {
            log.warn("Skipped organization sync: reason=missingLogin, scopeId={}", scopeId);
            return null;
        }
        String logScopeId = scopeId.toString();

        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        var read = reads.readRepeatedly(
                source,
                new Query<>(GET_ORGANIZATION_DOCUMENT, Waiter.SYNC, "organization", GHOrganization.class),
                new Arguments(Map.of("login", organizationLogin), Map.of(), null));
        GHOrganization answered = read.value();
        if (answered == null) {
            log.warn(
                    "Skipped organization sync: reason={}, scopeId={}",
                    read.failure() == null ? "notFound" : "requestFailed",
                    logScopeId);
            return null;
        }

        Long providerId = identityProviders
                .findId(IdentityProviderType.GITHUB, GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("IdentityProvider not found for GitHub"));
        var dto = convertToDTO(answered);
        Organization organization = sourceWrites.write(grant, () -> organizationProcessor.process(dto, providerId));
        if (organization == null) return null;

        SyncedOrganization synced = storeMembers(organization, grant, members(source, organization, answered, read));
        organization.setLastSyncAt(Instant.now());

        log.info(
                "Synced organization: orgId={}, organizationId={}, rosterComplete={}",
                organization.getNativeId(),
                organization.getId(),
                synced.rosterComplete());
        return synced;
    }

    /**
     * @param rosterComplete whether GitHub listed every member, so that a person it omits is no member any more
     * @param listedUserIds the stored people whom GitHub listed
     */
    public record SyncedOrganization(
            Organization organization, boolean rosterComplete, Set<Long> listedUserIds, SourceGrant grant) {}

    /** Completes the members that came with the organization. */
    private ListRead<GHOrganizationMemberEdge> members(
            Grant source, Organization organization, GHOrganization answered, Read<GHOrganization> read) {
        var first = answered.getMembersWithRole();
        if (first == null || first.getEdges() == null) return new Incomplete<>(List.of(), Stop.UNREADABLE);
        var args = new Arguments(Map.of("login", organization.getLogin()), Map.of(), new Page(LARGE_PAGE_SIZE, true));
        var listed = reads.rest(
                source,
                MEMBERS.of("organization.databaseId", organization.getNativeId()),
                args,
                first.getEdges(),
                read.answer()
                        .at("/organization/membersWithRole/pageInfo/hasNextPage")
                        .isBoolean(),
                first.getPageInfo());
        if (listed instanceof Whole<GHOrganizationMemberEdge>(var members)
                && read.unanswered().stream().anyMatch(gap -> gap.path().startsWith(MEMBERS.field() + ".")))
            return new Incomplete<>(members, Stop.HIDDEN_ENTRY);
        return listed;
    }

    /** Stores each listed member. Only a whole list removes the members that it does not name. */
    private SyncedOrganization storeMembers(
            Organization organization, SourceGrant grant, ListRead<GHOrganizationMemberEdge> listed) {
        var members = switch (listed) {
            case Whole<GHOrganizationMemberEdge>(var all) -> all;
            case Incomplete<GHOrganizationMemberEdge>(var some, var _) -> some;
        };
        // GitHub lists only the public members to a token without access to all of them, and then it names no role. An
        // organization always has an owner, so an empty list is not complete either.
        boolean rosterComplete = listed instanceof Whole
                && !members.isEmpty()
                && members.stream().allMatch(edge -> edge.getRole() != null);

        Set<Long> syncedUserIds = new HashSet<>();
        Set<Long> seen = new HashSet<>();
        for (var edge : members) {
            var member = edge.getNode();
            if (member == null || member.getDatabaseId() == null) continue;
            if (!seen.add(member.getDatabaseId().longValue())) continue;
            GitHubUserDTO userDTO = convertUserToDTO(member);
            long databaseId = Objects.requireNonNull(userDTO.getDatabaseId());
            Long keptUserId = sourceWrites.writeWithRetry(
                    grant,
                    () -> storeMembership(
                            organization.getId(), userDTO, organization.getProviderId(), databaseId, edge.getRole()));
            if (keptUserId != null) syncedUserIds.add(keptUserId);
        }

        if (rosterComplete) {
            sourceWrites.write(grant, () -> {
                removeStaleMemberships(organization, syncedUserIds);
                return null;
            });
        } else {
            log.warn(
                    "Skipped stale membership removal: reason={}, organizationId={}",
                    listed instanceof Whole ? "publicMembersOnly" : "incompleteList",
                    organization.getId());
        }
        return new SyncedOrganization(organization, rosterComplete, syncedUserIds, grant);
    }

    /**
     * Stores one listed member and returns the person's id, or null when no membership is kept. An erased person is
     * resolved and excluded: no relation, and stale removal deletes a stored one. The check runs in the transaction that
     * writes, so it wakes the restricted-identity sweep after the row commits. A row the database refused for an erasure
     * is not kept (#6185).
     */
    private @Nullable Long storeMembership(
            Long organizationId,
            GitHubUserDTO member,
            long providerId,
            long databaseId,
            @Nullable GHOrganizationMemberRole role) {
        User user = userProcessor.ensureExists(member, providerId);
        if (user == null || erased.erased(providerId, databaseId)) {
            return null;
        }
        Long userId = user.getId();
        int stored = role == null
                ? organizationMembershipRepository.upsertMembershipWithoutRole(organizationId, userId)
                : organizationMembershipRepository.upsertMembership(
                        organizationId, userId, mapRole(role), role.name(), null);
        return stored > 0 ? userId : null;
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
        if (graphQlRole == GHOrganizationMemberRole.ADMIN) {
            return OrganizationMemberRole.ADMIN;
        }
        return OrganizationMemberRole.MEMBER;
    }
}
