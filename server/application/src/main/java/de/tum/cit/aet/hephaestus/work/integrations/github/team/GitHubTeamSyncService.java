package de.tum.cit.aet.hephaestus.work.integrations.github.team;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;
import static de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubSyncConstants.LARGE_PAGE_SIZE;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Arguments;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.ListQuery;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHTeam;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHTeamMemberEdge;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHTeamMemberRole;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHTeamPrivacy;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHTeamRepositoryEdge;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.work.integrations.github.team.dto.GitHubTeamEventDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.spi.ListRead;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Stop;
import de.tum.cit.aet.hephaestus.work.spi.ListRead.Whole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * Service for synchronizing GitHub teams via GraphQL API.
 * <p>
 * This service fetches teams for an organization via GraphQL and delegates to
 * {@link GitHubTeamProcessor} for persistence, ensuring a single source of truth
 * for team processing logic.
 * <p>
 * It also handles synchronization of team memberships by creating
 * {@link TeamMembership} records for each member returned by the GraphQL query.
 */
@Service
public class GitHubTeamSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitHubTeamSyncService.class);
    private static final ListQuery<GHTeam> TEAMS = ListQuery.nodes(
                    "GetOrganizationTeams", "organization.teams", GHTeam.class)
            .allCounted();
    // GitHub can count what it does not list, such as inherited members, so these lists need not reach its count.
    private static final ListQuery<GHTeamMemberEdge> MEMBERS =
            ListQuery.edges("GetTeamMembers", "organization.team.members", GHTeamMemberEdge.class);
    private static final ListQuery<GHTeamRepositoryEdge> REPOSITORIES =
            ListQuery.edges("GetTeamRepositories", "organization.team.repositories", GHTeamRepositoryEdge.class);

    private final TeamRepository teamRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final RepositoryRepository repositoryRepository;
    private final OrganizationRepository organizationRepository;
    private final GitHubTeamProcessor teamProcessor;
    private final GitHubUserProcessor userProcessor;
    private final ErasedScmPeople erased;
    private final SourceWrites sourceWrites;
    private final GitHubReads reads;

    public GitHubTeamSyncService(
            TeamRepository teamRepository,
            TeamMembershipRepository teamMembershipRepository,
            RepositoryRepository repositoryRepository,
            OrganizationRepository organizationRepository,
            GitHubTeamProcessor teamProcessor,
            GitHubUserProcessor userProcessor,
            ErasedScmPeople erased,
            SourceWrites sourceWrites,
            GitHubReads reads) {
        this.teamRepository = teamRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.repositoryRepository = repositoryRepository;
        this.organizationRepository = organizationRepository;
        this.teamProcessor = teamProcessor;
        this.userProcessor = userProcessor;
        this.erased = erased;
        this.sourceWrites = sourceWrites;
        this.reads = reads;
    }

    /**
     * Synchronizes all teams for an organization using GraphQL.
     * <p>
     * This method fetches all teams from the organization, processes them using
     * {@link GitHubTeamProcessor}, and also synchronizes team memberships.
     *
     * @param scopeId       the scope ID for authentication
     * @param organizationLogin the GitHub organization login to sync teams for
     * @return the number of teams synced; empty when GitHub did not list every team, also if the listed ones are stored
     */
    public OptionalInt syncTeamsForOrganization(Long scopeId, String organizationLogin) {
        if (organizationLogin == null || organizationLogin.isBlank()) {
            log.warn("Skipped team sync: reason=missingOrgLogin, scopeId={}", scopeId);
            return OptionalInt.empty();
        }
        String logScopeId = scopeId.toString();

        Organization organization = teamProcessor.findOrganization(organizationLogin);
        if (organization == null) {
            log.warn("Skipped team sync: reason=organizationNotFound, scopeId={}", logScopeId);
            return OptionalInt.empty();
        }
        Long organizationId = organization.getId();
        Long organizationNativeId = organization.getNativeId();

        var source = reads.begin(scopeId);
        SourceGrant grant = GitHubReads.writeGrant(source);
        List<FetchedTeam> fetched = new ArrayList<>();
        // A list of one team without a stated end can be of another team, so it does not prove which teams are gone.
        var doubtful = new AtomicBoolean();
        var stop = reads.pages(
                source,
                TEAMS.of("organization.databaseId", organizationNativeId),
                new Arguments(Map.of("login", organizationLogin), Map.of(), new Page(LARGE_PAGE_SIZE, true)),
                page -> {
                    if (page.hidden()) return Stop.HIDDEN_ENTRY;
                    var answered = page.answer().at("/organization/teams/nodes");
                    for (int i = 0; i < page.items().size(); i++) {
                        var team = page.items().get(i);
                        var members = members(page.grant(), team, answered.path(i), organizationLogin);
                        var moved = movedFrom(members);
                        var repositories = moved == null
                                ? repositories(page.grant(), team, answered.path(i), organizationLogin)
                                : null;
                        if (moved == null) moved = movedFrom(repositories);
                        if (moved != null) {
                            // To store the listed team would take the slug from the team that has it now.
                            fetched.clear();
                            return moved;
                        }
                        if (isUnreadable(members) || isUnreadable(repositories)) doubtful.set(true);
                        fetched.add(new FetchedTeam(team, members, repositories));
                    }
                    return null;
                });
        boolean complete = stop == null && !doubtful.get();
        if (!complete) log.warn("Skipped stale team removal: reason=incompleteList, scopeId={}", logScopeId);
        // GitHub has answered for every team. Each team's members and repositories take their own transaction: a
        // disconnect waits for the write that holds the connection, and one write of a large organization outlasts
        // its lock bound.
        List<StoredTeam> stored = sourceWrites.writeWithRetry(
                grant, () -> storeTeams(organizationId, scopeId, fetched, complete, logScopeId));
        int permissions = 0;
        for (StoredTeam team : stored) {
            permissions += sourceWrites.writeWithRetry(grant, () -> storeAccess(team));
        }
        log.info(
                "Completed team sync: scopeId={}, teamCount={}, permissionCount={}, complete={}",
                logScopeId,
                stored.size(),
                permissions,
                complete);
        return complete ? OptionalInt.of(stored.size()) : OptionalInt.empty();
    }

    /** One team as GitHub listed it, with its members and repositories; null where GitHub sent none. */
    private record FetchedTeam(
            GHTeam team,
            @Nullable ListRead<GHTeamMemberEdge> members,
            @Nullable ListRead<GHTeamRepositoryEdge> repositories) {}

    private static boolean isUnreadable(@Nullable ListRead<?> read) {
        return read instanceof Incomplete<?>(var _, var stop) && stop == Stop.UNREADABLE;
    }

    /** Why the slug no longer leads to the listed team, or null. */
    private static @Nullable Stop movedFrom(@Nullable ListRead<?> read) {
        return read instanceof Incomplete<?>(var _, var stop)
                        && (stop == Stop.OTHER_RESOURCE || stop == Stop.NOT_VISIBLE)
                ? stop
                : null;
    }

    private static <T> List<T> listed(ListRead<T> read) {
        return switch (read) {
            case Whole<T>(var all) -> all;
            case Incomplete<T>(var some, var _) -> some;
        };
    }

    /** A stored team, with the members and repositories that GitHub listed for it. */
    private record StoredTeam(long teamId, FetchedTeam fetched) {}

    /** Stores the teams that GitHub listed, resolves parent teams, and removes deleted teams if the listing is complete. */
    private List<StoredTeam> storeTeams(
            Long organizationId, Long scopeId, List<FetchedTeam> fetched, boolean complete, String logScopeId) {
        Organization organization =
                organizationRepository.findById(organizationId).orElse(null);
        if (organization == null) {
            return List.of();
        }
        // No repository for org-level teams.
        ProcessingContext context =
                ProcessingContext.forSync(scopeId, organization.getProviderId(), IdentityProviderType.GITHUB);
        Set<Long> syncedTeamIds = new HashSet<>();
        // GitHub native ID -> persisted Team, for parent resolution after all teams are saved.
        Map<Long, Team> syncedTeamsByNativeId = new HashMap<>();
        List<StoredTeam> stored = new ArrayList<>();
        for (FetchedTeam entry : fetched) {
            GHTeam graphQlTeam = entry.team();
            Team team = processTeam(graphQlTeam, organization, context);
            if (team == null) {
                continue;
            }
            syncedTeamIds.add(team.getNativeId());
            syncedTeamsByNativeId.put(team.getNativeId(), team);
            stored.add(new StoredTeam(Objects.requireNonNull(team.getId()), entry));
        }

        // Parents resolve after every team is persisted, so a child listed before its parent still finds it.
        resolveParents(syncedTeamsByNativeId, fetched, complete, Objects.requireNonNull(organization.getProviderId()));

        // Only a complete listing removes stale teams: an aborted one (rate limit, error, pagination limit,
        // another organization on the login) would delete teams that still exist.
        if (complete) {
            removeDeletedTeams(organization, syncedTeamIds, context);
        }
        return stored;
    }

    /** Stores one team's memberships and repository permissions, unless the team was deleted meanwhile. */
    private int storeAccess(StoredTeam stored) {
        Team team = teamRepository.findById(stored.teamId()).orElse(null);
        if (team == null) {
            return 0;
        }
        FetchedTeam fetched = stored.fetched();
        if (fetched.members() != null) {
            syncTeamMemberships(team, fetched.members());
        }
        return fetched.repositories() == null ? 0 : syncTeamRepoPermissions(team, fetched.repositories());
    }

    /**
     * Processes a single GraphQL team and persists it.
     *
     * @param graphQlTeam       the GraphQL team object
     * @param organization      the organization that lists the team
     * @param context           the processing context
     * @return the persisted Team entity, or null if processing failed
     */
    private @Nullable Team processTeam(GHTeam graphQlTeam, Organization organization, ProcessingContext context) {
        GitHubTeamEventDTO.GitHubTeamDTO dto = convertToDTO(graphQlTeam);
        Team team = teamProcessor.process(dto, organization, EventContext.from(context));

        if (team != null) {
            // NOTE: parentId resolution is deferred to resolveParents()
            // which runs after all teams have been persisted. This ensures parent
            // teams are available for lookup regardless of processing order.

            // Update last synced timestamp
            team.setLastSyncAt(Instant.now());
            team = teamRepository.save(team);
        }

        return team;
    }

    /**
     * Sets the parent of each listed team, after all of them are stored. A list that is not whole changes a parent only
     * where it is known: GitHub says that the team has none, or names one that is stored.
     */
    private void resolveParents(
            Map<Long, Team> listedByNativeId, List<FetchedTeam> fetched, boolean complete, long providerId) {
        for (FetchedTeam entry : fetched) {
            Integer nativeId = entry.team().getDatabaseId();
            Team child = nativeId == null ? null : listedByNativeId.get(nativeId.longValue());
            if (child == null) continue;
            GHTeam named = entry.team().getParentTeam();
            Long parentNativeId = named == null || named.getDatabaseId() == null
                    ? null
                    : named.getDatabaseId().longValue();
            Team parent = parentNativeId == null ? null : listedByNativeId.get(parentNativeId);
            // A whole list removes a team that it does not name, so that one is no parent.
            if (named != null && parent == null && !complete) {
                parent = parentNativeId == null
                        ? null
                        : teamRepository
                                .findByNativeIdAndProviderId(parentNativeId, providerId)
                                .orElse(null);
                if (parent == null) continue;
            }
            Long parentId = parent == null ? null : parent.getId();
            if (!Objects.equals(parentId, child.getParentId())) {
                child.setParentId(parentId);
                teamRepository.save(child);
            }
        }
    }

    /**
     * Synchronizes team memberships from the GraphQL response.
     * <p>
     * For each member edge, this method ensures the user exists and creates or updates a
     * TeamMembership record with the correct role. If the list is complete, it then removes members GitHub no longer
     * lists.
     *
     * @param team        the Team entity
     * @param memberEdges the member edges of the team, fetched before the write transaction
     */
    private void syncTeamMemberships(Team team, ListRead<GHTeamMemberEdge> memberEdges) {
        // Build existing memberships map for efficient lookup and role update
        Map<Long, TeamMembership> existingMemberships = team.getMemberships().stream()
                .collect(Collectors.toMap(tm -> tm.getUser().getId(), tm -> tm));

        Set<Long> syncedMemberIds = new HashSet<>();

        for (var memberEdge : listed(memberEdges)) {
            if (memberEdge.getNode() == null || memberEdge.getNode().getDatabaseId() == null) {
                continue;
            }

            GHUser graphQlUser = memberEdge.getNode();
            GHTeamMemberRole graphQlRole = memberEdge.getRole();

            // Convert GraphQL role to TeamMembership.Role
            TeamMembership.Role role = (graphQlRole == GHTeamMemberRole.MAINTAINER)
                    ? TeamMembership.Role.MAINTAINER
                    : TeamMembership.Role.MEMBER;

            // Convert GraphQL User to GitHubUserDTO and ensure user exists
            GitHubUserDTO userDTO = convertUserToDTO(graphQlUser);
            long providerId = team.getProviderId();
            User user = userProcessor.ensureExists(userDTO, providerId);

            // An erased person is resolved and excluded: no relation, and stale removal deletes a stored one (#6185).
            if (user != null && !erased.erased(providerId, Objects.requireNonNull(userDTO.getDatabaseId()))) {
                syncedMemberIds.add(user.getId());

                TeamMembership existingMembership = existingMemberships.get(user.getId());
                if (existingMembership != null) {
                    // Update role if changed
                    if (existingMembership.getRole() != role
                            || !Objects.equals(
                                    existingMembership.getNativeRole(),
                                    graphQlRole == null ? null : graphQlRole.name())) {
                        log.debug(
                                "Updated team membership role: userId={}, teamName={}, oldRole={}, newRole={}",
                                user.getId(),
                                sanitizeForLog(team.getName()),
                                existingMembership.getRole(),
                                role);
                        existingMembership.setRole(role);
                        existingMembership.setNativeRole(graphQlRole == null ? null : graphQlRole.name());
                        teamMembershipRepository.save(existingMembership);
                    }
                } else {
                    // Create new membership
                    TeamMembership membership = new TeamMembership(team, user, role);
                    membership.setNativeRole(graphQlRole == null ? null : graphQlRole.name());
                    teamMembershipRepository.save(membership);
                    log.debug(
                            "Created team membership: userId={}, teamName={}, role={}",
                            user.getId(),
                            sanitizeForLog(team.getName()),
                            role);
                }
            }
        }

        if (memberEdges instanceof Whole) {
            removeStaleTeamMemberships(team, syncedMemberIds);
        } else {
            log.warn(
                    "Skipped stale team membership removal: reason=incompleteMemberList, teamName={}",
                    sanitizeForLog(team.getName()));
        }
    }

    /**
     * Synchronizes team repository permissions from the GraphQL response.
     * <p>
     * For each repository edge, this method creates or updates TeamRepositoryPermission
     * records with the correct permission level. If the list is complete, the team's permissions are replaced by it;
     * otherwise the permissions it does not hold stay.
     *
     * @param team      the Team entity
     * @param repoEdges the repository edges of the team, fetched before the write transaction
     * @return number of permissions synced for monitored repositories
     */
    private int syncTeamRepoPermissions(Team team, ListRead<GHTeamRepositoryEdge> repoEdges) {
        Set<TeamRepositoryPermission> freshPermissions = new HashSet<>();
        Long providerId = team.getProviderId();

        for (var repoEdge : listed(repoEdges)) {
            if (repoEdge.getNode() == null || repoEdge.getNode().getDatabaseId() == null) {
                continue;
            }

            Long repoNativeId = repoEdge.getNode().getDatabaseId().longValue();
            String repoName = repoEdge.getNode().getNameWithOwner();

            // Look up by native ID + provider (NOT by internal auto-increment ID).
            // GitHub's databaseId is the provider's native numeric ID, which is different
            // from our internal auto-increment primary key.
            var repoOpt = repositoryRepository.findByNativeIdAndProviderId(repoNativeId, providerId);
            if (repoOpt.isEmpty()) {
                log.trace(
                        "Skipping unmonitored repository: teamName={}, repoNativeId={}, repoName={}",
                        sanitizeForLog(team.getName()),
                        repoNativeId,
                        sanitizeForLog(repoName));
                continue;
            }

            Repository repo = repoOpt.get();
            log.trace(
                    "Found monitored repository for team: teamName={}, repoNativeId={}, internalId={}, repoName={}",
                    sanitizeForLog(team.getName()),
                    repoNativeId,
                    repo.getId(),
                    sanitizeForLog(repoName));

            TeamRepositoryPermission.PermissionLevel level = convertPermission(repoEdge.getPermission());

            // Find existing permission or create new (compare by internal repository ID)
            final Long internalRepoId = repo.getId();
            TeamRepositoryPermission permission = team.getRepoPermissions().stream()
                    .filter(existing -> Objects.equals(existing.getRepository().getId(), internalRepoId))
                    .findFirst()
                    .orElseGet(() -> new TeamRepositoryPermission(team, repo, level));

            permission.setPermission(level);
            freshPermissions.add(permission);
        }

        // Save permissions via cascade
        int existingCount = team.getRepoPermissions().size();
        if (repoEdges instanceof Whole) {
            team.clearAndAddRepoPermissions(freshPermissions);
        } else {
            log.warn(
                    "Skipped stale team permission removal: reason=incompleteRepositoryList, teamName={}",
                    sanitizeForLog(team.getName()));
            freshPermissions.forEach(team::addRepoPermission);
        }
        log.debug(
                "Synced team repository permissions: teamName={}, existingCount={}, newCount={}",
                sanitizeForLog(team.getName()),
                existingCount,
                freshPermissions.size());

        // Explicitly save team to persist cascaded permissions
        teamRepository.save(team);
        return freshPermissions.size();
    }

    /**
     * Converts GraphQL GHRepositoryPermission to TeamRepositoryPermission.PermissionLevel.
     */
    private TeamRepositoryPermission.PermissionLevel convertPermission(GHRepositoryPermission graphQlPermission) {
        if (graphQlPermission == null) {
            return TeamRepositoryPermission.PermissionLevel.READ;
        }
        return switch (graphQlPermission) {
            case ADMIN -> TeamRepositoryPermission.PermissionLevel.ADMIN;
            case MAINTAIN -> TeamRepositoryPermission.PermissionLevel.MAINTAIN;
            case WRITE -> TeamRepositoryPermission.PermissionLevel.WRITE;
            case TRIAGE -> TeamRepositoryPermission.PermissionLevel.TRIAGE;
            case READ -> TeamRepositoryPermission.PermissionLevel.READ;
        };
    }

    /** The members that came with the team, completed; null if GitHub sent no members connection. */
    private @Nullable ListRead<GHTeamMemberEdge> members(Grant source, GHTeam team, JsonNode answered, String login) {
        var first = team.getMembers();
        if (first == null || first.getEdges() == null) return null;
        return rest(source, MEMBERS, team, login, first.getEdges(), answered.path("members"), first.getPageInfo());
    }

    /** The repositories that came with the team, completed; null if GitHub sent no repositories connection. */
    private @Nullable ListRead<GHTeamRepositoryEdge> repositories(
            Grant source, GHTeam team, JsonNode answered, String login) {
        var first = team.getRepositories();
        if (first == null || first.getEdges() == null) return null;
        return rest(
                source,
                REPOSITORIES,
                team,
                login,
                first.getEdges(),
                answered.path("repositories"),
                first.getPageInfo());
    }

    /** The follow-up query names the team by its slug, which can meanwhile belong to a different team. */
    private <T> ListRead<T> rest(
            Grant source,
            ListQuery<T> query,
            GHTeam team,
            String login,
            List<T> first,
            JsonNode connection,
            @Nullable GHPageInfo info) {
        Integer id = team.getDatabaseId();
        return reads.rest(
                source,
                query.of("organization.team.databaseId", id == null ? null : id.longValue()),
                new Arguments(
                        Map.of("orgLogin", login, "teamSlug", team.getSlug()),
                        Map.of(),
                        new Page(LARGE_PAGE_SIZE, true)),
                first,
                connection.at("/pageInfo/hasNextPage").isBoolean(),
                info);
    }

    /**
     * Removes team memberships for users who are no longer members of the team.
     *
     * @param team            the Team entity
     * @param syncedMemberIds the set of user IDs that are still members
     */
    private void removeStaleTeamMemberships(Team team, Set<Long> syncedMemberIds) {
        Set<TeamMembership> currentMemberships = team.getMemberships();
        int removed = 0;

        for (TeamMembership membership : new HashSet<>(currentMemberships)) {
            if (!syncedMemberIds.contains(membership.getUser().getId())) {
                teamMembershipRepository.delete(membership);
                team.removeMembership(membership);
                removed++;
            }
        }

        if (removed > 0) {
            log.debug("Removed stale team memberships: teamName={}, membershipCount={}", team.getName(), removed);
        }
    }

    /**
     * Removes teams that no longer exist in the organization.
     *
     * @param organization      the organization that was listed
     * @param syncedTeamIds     the set of team IDs that were synced
     * @param context           the processing context
     */
    private void removeDeletedTeams(Organization organization, Set<Long> syncedTeamIds, ProcessingContext context) {
        long providerId = Objects.requireNonNull(context.providerId());
        List<Team> existingTeams = teamRepository.findAllByOrganizationIdAndProviderId(
                Objects.requireNonNull(organization.getId()), providerId);
        int removed = 0;

        for (Team team : existingTeams) {
            if (!syncedTeamIds.contains(team.getNativeId())) {
                teamProcessor.delete(team.getNativeId(), providerId, EventContext.from(context));
                removed++;
            }
        }

        if (removed > 0) {
            log.info("Removed stale teams: scopeId={}, teamCount={}", context.scopeId(), removed);
        }
    }

    /**
     * Converts a GraphQL Team to a GitHubTeamDTO.
     *
     * @param graphQlTeam the GraphQL team object
     * @return the DTO for use with GitHubTeamProcessor
     */
    private GitHubTeamEventDTO.GitHubTeamDTO convertToDTO(GHTeam graphQlTeam) {
        Long databaseId = graphQlTeam.getDatabaseId() != null
                ? graphQlTeam.getDatabaseId().longValue()
                : null;

        String privacy = mapPrivacy(graphQlTeam.getPrivacy());
        String htmlUrl = graphQlTeam.getUrl() != null ? graphQlTeam.getUrl().toString() : null;
        Instant createdAt =
                graphQlTeam.getCreatedAt() != null ? graphQlTeam.getCreatedAt().toInstant() : null;
        Instant updatedAt =
                graphQlTeam.getUpdatedAt() != null ? graphQlTeam.getUpdatedAt().toInstant() : null;

        return new GitHubTeamEventDTO.GitHubTeamDTO(
                databaseId,
                graphQlTeam.getId(),
                graphQlTeam.getName(),
                graphQlTeam.getSlug(),
                graphQlTeam.getDescription(),
                privacy,
                null, // permission - not available in team query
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

        return new GitHubUserDTO(
                databaseId,
                databaseId,
                graphQlUser.getLogin(),
                avatarUrl,
                null, // htmlUrl - not fetched in the query
                graphQlUser.getName(),
                null // email - not fetched in the query
                );
    }

    /**
     * Maps GraphQL GHTeamPrivacy enum to string for DTO.
     *
     * @param privacy the GraphQL GHTeamPrivacy enum value
     * @return the privacy string, or null if privacy is null
     */
    private @Nullable String mapPrivacy(@Nullable GHTeamPrivacy privacy) {
        if (privacy == null) {
            return null;
        }
        return switch (privacy) {
            case SECRET -> "secret";
            case VISIBLE -> "visible";
        };
    }
}
