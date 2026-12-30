package de.tum.cit.aet.hephaestus.work.integrations.gitlab.team;

import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabMembershipEvidence;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabAccessLevel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabMemberUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamHolder;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceTeamMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceTeamMembershipAdapter.TeamsSyncedEvent;
import de.tum.cit.aet.hephaestus.work.sync.SyncRunLostException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Service;

/**
 * Network calls must hold no database connection; use explicit transactions because Spring ignores self-invocation.
 * Incomplete listings retain memberships; {@link WorkspaceTeamMembershipAdapter} must know whether reconciliation is complete.
 */
@Service
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true", matchIfMissing = false)
public class GitLabTeamSyncService {

    private static final Logger log = LoggerFactory.getLogger(GitLabTeamSyncService.class);
    private static final String GET_GROUP_DESCENDANTS_DOCUMENT = "GetGroupDescendants";
    private static final String GET_GROUP_DOCUMENT = "GetGroup";
    private static final String GET_GROUP_MEMBERS_DOCUMENT = "GetGroupMembers";
    private static final String GET_GROUPS_BY_IDS_DOCUMENT = "GetGroupsByIds";
    private static final String GET_GROUP_MEMBER_DOCUMENT = "GetGroupMember";
    private static final String GROUP_GLOBAL_ID_PREFIX = "gid://gitlab/Group/";
    private static final String USER_GLOBAL_ID_PREFIX = "gid://gitlab/User/";
    private static final int TEAM_PAGE_SIZE = 20;
    private static final int MEMBER_PAGE_SIZE = 100;

    /** Project collaborators who belong to the subgroup's team: developers and reporters, such as students. */
    private static final List<RepositoryCollaborator.Permission> TEAM_COLLABORATOR_PERMISSIONS =
            List.of(RepositoryCollaborator.Permission.WRITE, RepositoryCollaborator.Permission.TRIAGE);

    private final TeamRepository teamRepository;
    private final TeamMembershipRepository teamMembershipRepository;
    private final RepositoryRepository repositoryRepository;
    private final GitLabGraphQlClientProvider graphQlClientProvider;
    private final GitLabGraphQlResponseHandler responseHandler;
    private final GitLabTeamProcessor teamProcessor;
    private final GitLabUserService gitLabUserService;
    private final GitLabOrganizationLinkService organizationLinkService;
    private final GitLabSyncProperties gitLabProperties;
    private final RepositoryCollaboratorRepository collaboratorRepository;
    private final SourceWrites sourceWrites;
    private final @Nullable WorkspaceTeamMembershipAdapter teamMembershipListener;

    public GitLabTeamSyncService(
            TeamRepository teamRepository,
            TeamMembershipRepository teamMembershipRepository,
            RepositoryRepository repositoryRepository,
            GitLabGraphQlClientProvider graphQlClientProvider,
            GitLabGraphQlResponseHandler responseHandler,
            GitLabTeamProcessor teamProcessor,
            GitLabUserService gitLabUserService,
            GitLabOrganizationLinkService organizationLinkService,
            GitLabSyncProperties gitLabProperties,
            RepositoryCollaboratorRepository collaboratorRepository,
            SourceWrites sourceWrites,
            @Nullable WorkspaceTeamMembershipAdapter teamMembershipListener) {
        this.teamRepository = teamRepository;
        this.teamMembershipRepository = teamMembershipRepository;
        this.repositoryRepository = repositoryRepository;
        this.graphQlClientProvider = graphQlClientProvider;
        this.responseHandler = responseHandler;
        this.teamProcessor = teamProcessor;
        this.gitLabUserService = gitLabUserService;
        this.organizationLinkService = organizationLinkService;
        this.gitLabProperties = gitLabProperties;
        this.collaboratorRepository = collaboratorRepository;
        this.sourceWrites = sourceWrites;
        this.teamMembershipListener = teamMembershipListener;
    }

    /**
     * Synchronizes all descendant subgroups of a GitLab group as teams.
     * <p>
     * NOT @Transactional — orchestrator writes through {@link SourceWrites} in short transactions
     * so DB connections are not held during API calls or throttle delays.
     *
     * @param scopeId       the workspace/scope ID
     * @param groupFullPath the root group full path (e.g., "training.fixture.invalid/workshop")
     * @return the teams synced, and whether GitLab listed the whole team graph and every team's members
     * @throws ConnectionEndedException as {@link SourceWrites#againAfterRenewal} throws it; no later answer is stored
     */
    public Result syncTeamsForGroup(Long scopeId, String groupFullPath) {
        if (groupFullPath == null || groupFullPath.isBlank()) {
            log.warn("Skipped team sync: reason=missingGroupPath, scopeId={}", scopeId);
            return Result.INCOMPLETE;
        }

        Long providerId = organizationLinkService
                .groupWriteProviderId(scopeId, groupFullPath)
                .orElse(null);
        if (providerId == null) {
            log.warn("Skipped team sync: reason=groupNotThisScopes, scopeId={}, groupPath={}", scopeId, groupFullPath);
            return Result.INCOMPLETE;
        }
        return sourceWrites.againAfterRenewal(
                scopeId, IntegrationKind.GITLAB, () -> syncTeams(scopeId, groupFullPath, providerId));
    }

    private Result syncTeams(Long scopeId, String groupFullPath, Long providerId) {
        SourceGrant grant = sourceWrites.begin(scopeId, IntegrationKind.GITLAB);
        Long groupId = organizationLinkService.connectedGroupId(scopeId).orElse(null);
        if (groupId == null) {
            log.warn("Skipped team sync: reason=noConnectedGroup, scopeId={}, groupPath={}", scopeId, groupFullPath);
            return Result.INCOMPLETE;
        }
        Organization organization = organizationLinkService
                .connectedOrganization(groupId, providerId)
                .orElse(null);
        if (organization == null) {
            log.warn("Skipped team sync: reason=groupNotStored, scopeId={}, groupPath={}", scopeId, groupFullPath);
            return Result.INCOMPLETE;
        }
        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());

        // Phase A: Fetch the root group itself, then its descendants. The root
        // team anchors the parent chain so staff members (inherited from the
        // root group down to every subgroup in GitLab's permission model) live
        // on the root, not duplicated into every child.
        List<GitLabDescendantGroupResponse> groups = new ArrayList<>();
        GitLabDescendantGroupResponse root = fetchRootGroup(client, scopeId, groupFullPath, groupId);
        if (root != null) {
            groups.add(root);
        }
        boolean descendantsComplete = listDescendantGroups(client, scopeId, groupFullPath, groupId, groups);
        // Only a whole graph proves a team is gone: an unreadable root or a partial descendant listing must not
        // delete teams or reconcile memberships.
        boolean graphComplete = root != null && descendantsComplete;

        log.info("Phase A complete: groupPath={}, teamsFound={} (root={})", groupFullPath, groups.size(), root != null);

        if (groups.isEmpty()) {
            log.info("No groups found for team sync: groupPath={}", groupFullPath);
            return Result.INCOMPLETE;
        }

        // Phase B: Store the teams, parents before their subgroups, so that each one finds the row of its parent
        groups.sort(Comparator.comparingLong(
                group -> group.fullPath().chars().filter(c -> c == '/').count()));
        Map<Long, GitLabDescendantGroupResponse> listed = new LinkedHashMap<>();
        groups.forEach(group -> listed.put(extractNumericId(group.id()), group));
        Map<Long, Long> leftOrganizationIds = findLeftOrganizations(scopeId, organization, listed);
        listed.forEach((nativeId, group) -> sourceWrites.write(
                grant, () -> teamProcessor.process(group, organization, leftOrganizationIds.get(nativeId))));
        int totalSynced = listed.size();

        // Phase C: Sync members per team
        int totalMembers = 0;
        boolean membersComplete = true;
        var outage = new RepeatedOutage();
        for (Map.Entry<Long, GitLabDescendantGroupResponse> entry : RepeatedOutage.inRandomOrder(listed.entrySet())) {
            String fullPath = entry.getValue().fullPath();
            try {
                MemberSync members =
                        syncTeamMembers(client, grant, groupFullPath, entry.getKey(), fullPath, providerId);
                if (members.listing() == Listing.GROUP_CHANGED) {
                    // This graph cannot justify deleting the replacement or enrolling anyone from the old rows.
                    return new Result(totalSynced, false);
                }
                totalMembers += members.synced();
                membersComplete &= members.complete();
                outage.answered();
            } catch (SyncRunLostException | ConnectionEndedException e) {
                throw e;
            } catch (Exception e) {
                membersComplete = false;
                log.warn(
                        "Failed to sync members for team: groupPath={}, error={}",
                        fullPath,
                        e.getClass().getSimpleName());
                outage.failed(e);
                if (outage.endsThePass()) {
                    log.warn("Stopped team member sync: reason=twoFailedReadsInARow, groupPath={}", groupFullPath);
                    break;
                }
            }
        }
        log.info("Phase C complete: groupPath={}, totalMembers={}", groupFullPath, totalMembers);

        // Phase D: Sync team-repo permissions
        int totalPermissions = 0;
        for (Map.Entry<Long, GitLabDescendantGroupResponse> entry : listed.entrySet()) {
            String fullPath = entry.getValue().fullPath();
            try {
                totalPermissions += syncTeamRepoPermissions(grant, entry.getKey(), fullPath, providerId);
            } catch (SyncRunLostException | ConnectionEndedException e) {
                throw e;
            } catch (Exception e) {
                log.warn(
                        "Failed to sync repo permissions for team: groupPath={}, error={}",
                        fullPath,
                        e.getClass().getSimpleName());
            }
        }
        log.info("Phase D complete: groupPath={}, totalPermissions={}", groupFullPath, totalPermissions);

        // Only listed teams can supply members to the add-only listener after an incomplete roster read.
        if (graphComplete) {
            removeDeletedTeams(grant, organization, groupFullPath, listed.keySet());
        }

        // Phase G: Tell downstream consumers (e.g. workspace memberships) about the team graph.
        // Only fired when the whole graph was listed, and it says whether every team's members are
        // current: a team whose listing was incomplete kept old rows, which justify keeping someone
        // but not removing anyone else.
        boolean complete = graphComplete && membersComplete;
        if (graphComplete && teamMembershipListener != null) {
            try {
                teamMembershipListener.onTeamMembershipsSynced(new TeamsSyncedEvent(
                        grant.connection(),
                        scopeId,
                        Objects.requireNonNull(organization.getId()),
                        groupFullPath,
                        providerId,
                        complete));
            } catch (SyncRunLostException lost) {
                throw lost;
            } catch (Exception e) {
                log.warn(
                        "Failed to sync workspace members after team sync: groupPath={}, error={}",
                        groupFullPath,
                        e.getClass().getSimpleName());
            }
        }

        log.info(
                "GitLab team sync complete: groupPath={}, teams={}, members={}, permissions={}, complete={}",
                groupFullPath,
                totalSynced,
                totalMembers,
                totalPermissions,
                complete);

        return new Result(totalSynced, complete);
    }

    /**
     * What one team sync did.
     *
     * @param teams    the teams GitLab listed and this sync recorded
     * @param complete whether GitLab listed the whole team graph and every team's members. A stable graph can
     *                 remove unlisted teams. Workspace membership removals require complete rosters too.
     */
    public record Result(int teams, boolean complete) {
        static final Result INCOMPLETE = new Result(0, false);
    }

    /** One team's member listing: the members recorded, and whether both of its sources were read in full. */
    record MemberSync(int synced, Listing listing) {
        boolean complete() {
            return listing == Listing.COMPLETE;
        }
    }

    /** A project below the group whose members are read. */
    private record ProjectBelow(String path, String globalId) {}

    private enum Listing {
        COMPLETE,
        INCOMPLETE,
        GROUP_CHANGED
    }

    // Phase A.0: Fetch Root Group

    /**
     * Fetches the root group, which becomes a team as well, so that subgroups have a real parent row to point at.
     * A failure here is non-fatal: the root team is a parity-with-GitHub enhancement, not a prerequisite for the
     * descendants. Returns {@code null} if GitLab does not report the connected group readably.
     */
    private @Nullable GitLabDescendantGroupResponse fetchRootGroup(
            HttpGraphQlClient client, long scopeId, String groupFullPath, long groupId) {
        try {
            graphQlClientProvider.waitIfRateLimitLow(scopeId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted fetching root group: groupPath={}", groupFullPath);
            return null;
        }

        ClientGraphQlResponse response;
        try {
            response = ScmGraphQlRead.execute(
                    client.documentName(GET_GROUP_DOCUMENT).variable("fullPath", groupFullPath));
        } catch (Exception e) {
            log.warn(
                    "Failed to fetch root group: groupPath={}, error={}",
                    groupFullPath,
                    e.getClass().getSimpleName());
            return null;
        }

        var handleResult = responseHandler.handle(response, "root group " + groupFullPath, log);
        if (handleResult.action() != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE) {
            return null;
        }
        if (!Objects.requireNonNull(response).getErrors().isEmpty()) {
            log.warn("Skipped root group: reason=fieldErrors, groupPath={}", groupFullPath);
            return null;
        }
        if (!GitLabGraphQlResponseHandler.isGroup(response, groupId)) {
            log.warn("Skipped root group: reason=notTheConnectedGroup, groupPath={}", groupFullPath);
            return null;
        }

        GitLabDescendantGroupResponse root = response.field("group").toEntity(GitLabDescendantGroupResponse.class);
        if (!GitLabTeamProcessor.isReadable(root)) {
            log.warn("Skipped root group: reason=unreadable, groupPath={}", groupFullPath);
            return null;
        }
        return root;
    }

    // Phase A: Fetch Descendant Groups

    /** Adds each descendant group that GitLab lists to {@code listed}. Returns whether it listed all of them. */
    private boolean listDescendantGroups(
            HttpGraphQlClient client,
            long scopeId,
            String groupFullPath,
            long groupId,
            List<GitLabDescendantGroupResponse> listed) {
        String cursor = null;
        String previousCursor = null;
        int pageCount = 0;

        while (true) {
            pageCount++;
            if (pageCount >= MAX_PAGINATION_PAGES) {
                log.warn("Reached maximum pagination limit for descendant groups: groupPath={}", groupFullPath);
                return false;
            }

            try {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Interrupted during rate limit wait: groupPath={}", groupFullPath);
                return false;
            }

            int pageSize = adaptPageSize(TEAM_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId));

            ClientGraphQlResponse response = ScmGraphQlRead.execute(client.documentName(GET_GROUP_DESCENDANTS_DOCUMENT)
                    .variable("fullPath", groupFullPath)
                    .variable("first", pageSize)
                    .variable("after", cursor));

            var handleResult = responseHandler.handle(response, "descendant groups for " + groupFullPath, log);
            if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                return false;
            }

            // A subgroup whose parent field errored would read as a top-level group and lose its
            // parent link.
            if (!Objects.requireNonNull(response).getErrors().isEmpty()) {
                log.warn("Stopped descendant group sync: reason=fieldErrors, groupPath={}", groupFullPath);
                return false;
            }
            if (!GitLabGraphQlResponseHandler.isGroup(response, groupId)) {
                log.warn("Stopped descendant group sync: reason=notTheConnectedGroup, groupPath={}", groupFullPath);
                return false;
            }
            if (!responseHandler.isWholePage(response, "group.descendantGroups")) {
                log.warn("Stopped descendant group sync: reason=pageNotWhole, groupPath={}", groupFullPath);
                return false;
            }

            // Parse nodes
            List<GitLabDescendantGroupResponse> groups =
                    response.field("group.descendantGroups.nodes").toEntityList(GitLabDescendantGroupResponse.class);
            for (GitLabDescendantGroupResponse group : groups) {
                // A listed subgroup this sync cannot read, or whose parent it cannot identify, is
                // still on GitLab: dropping it would read as a deleted team or a top-level one.
                if (!GitLabTeamProcessor.isReadable(group) || GitLabTeamProcessor.parentNativeId(group) == null) {
                    log.warn(
                            "Stopped descendant group sync: reason=unreadableSubgroup, groupPath={}, subgroup={}",
                            groupFullPath,
                            group == null ? null : group.fullPath());
                    return false;
                }
                // The root group is a team too, so first-level subgroups legitimately have it as their parent.
                listed.add(group);
            }

            // Parse page info
            GitLabPageInfo pageInfo = Objects.requireNonNull(
                    response.field("group.descendantGroups.pageInfo").toEntity(GitLabPageInfo.class));
            if (!pageInfo.hasNextPage()) {
                return true;
            }

            cursor = pageInfo.endCursor();
            if (cursor == null) {
                log.warn(
                        "Pagination cursor is null despite hasNextPage=true: groupPath={}, page={}",
                        groupFullPath,
                        pageCount);
                return false;
            }
            if (responseHandler.isPaginationLoop(
                    cursor, previousCursor, "descendant groups for " + groupFullPath, log)) {
                return false;
            }
            previousCursor = cursor;

            throttle();
        }
    }

    // Phase B: Find the organization of each team

    /**
     * The listed teams that another connected group stored first and that GitLab no longer places in that group, each
     * with the ID of the organization that it left. Every other team stays with the organization that holds it. A path
     * decides nothing here: the parents are followed by their IDs, and if one of them is not known, the team stays.
     */
    private Map<Long, Long> findLeftOrganizations(
            long scopeId, Organization organization, Map<Long, GitLabDescendantGroupResponse> listed) {
        Map<Long, Optional<GitLabDescendantGroupResponse>> known = new HashMap<>();
        listed.forEach((nativeId, group) -> known.put(nativeId, Optional.of(group)));
        Map<Long, Long> left = new HashMap<>();
        for (TeamHolder holder : teamRepository.findHeldByAnotherOrganization(
                listed.keySet(),
                Objects.requireNonNull(organization.getProviderId()),
                Objects.requireNonNull(organization.getId()))) {
            if (isKnownOutside(scopeId, holder.teamNativeId(), holder.organizationNativeId(), known)) {
                left.put(holder.teamNativeId(), holder.organizationId());
            }
        }
        return left;
    }

    /** Whether the parents of a group are known up to the top level and {@code groupNativeId} is none of them. */
    private boolean isKnownOutside(
            long scopeId, long nativeId, long groupNativeId, Map<Long, Optional<GitLabDescendantGroupResponse>> known) {
        Set<Long> seen = new HashSet<>();
        long current = nativeId;
        while (current != groupNativeId && seen.add(current)) {
            GitLabDescendantGroupResponse group = known.computeIfAbsent(current, id -> fetchParentGroup(scopeId, id))
                    .orElse(null);
            if (group == null) return false;
            if (GitLabTeamProcessor.isTopLevel(group)) return true;
            Long parentNativeId = GitLabTeamProcessor.parentNativeId(group);
            if (parentNativeId == null) return false;
            current = parentNativeId;
        }
        return false;
    }

    /** The group as GitLab reports it now; empty when GitLab does not show it to this workspace or does not answer. */
    private Optional<GitLabDescendantGroupResponse> fetchParentGroup(long scopeId, long nativeId) {
        try {
            return fetchGroup(scopeId, nativeId);
        } catch (ConnectionEndedException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn(
                    "Could not read a parent group: groupId={}, error={}",
                    nativeId,
                    e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    // Phase C: Sync Members

    MemberSync syncTeamMembers(
            HttpGraphQlClient client,
            SourceGrant grant,
            String rootGroupFullPath,
            Long teamNativeId,
            String groupFullPath,
            Long providerId) {
        long scopeId = grant.workspaceId();
        // Phase C.1: Fetch all members via GraphQL OUTSIDE a transaction
        // to avoid holding a DB connection during network I/O and throttle delays.
        List<GitLabGroupMemberResponse> members = new ArrayList<>();
        Listing pages = fetchAllGroupMembers(client, scopeId, groupFullPath, teamNativeId, null, members);
        if (pages != Listing.COMPLETE) {
            return new MemberSync(0, pages);
        }
        Optional<Map<Long, ListedMember>> listing = listedMembers(groupFullPath, members);
        // An incomplete listing cannot change stored memberships or roles.
        if (listing.isEmpty()) {
            return new MemberSync(0, Listing.INCOMPLETE);
        }
        Map<Long, ListedMember> listedByNativeId = listing.get();
        var evidence = GitLabMembershipEvidence.read(
                client, graphQlClientProvider, responseHandler, scopeId, groupFullPath, teamNativeId);

        // Phase C.3: Apply the membership diff in a short transaction, only while this scope still
        // owns the group on the instance it was read from.
        return sourceWrites.write(grant, () -> {
            if (organizationLinkService
                    .groupWriteProviderId(scopeId, rootGroupFullPath)
                    .filter(providerId::equals)
                    .isEmpty()) {
                return new MemberSync(0, Listing.INCOMPLETE);
            }
            Team team = teamRepository
                    .findByNativeIdAndProviderId(teamNativeId, providerId)
                    .orElseThrow(() -> new IllegalStateException("Team not found: teamNativeId=" + teamNativeId));

            // Everyone is resolved before a membership changes: one person GitLab names and this sync cannot store
            // leaves every membership as it was.
            Map<User, ListedMember> listedUsers = new LinkedHashMap<>();
            for (ListedMember listed : listedByNativeId.values()) {
                // An erased person is resolved and excluded: no membership, the listing stays complete, and stale
                // removal deletes a membership that a sync stored again (#6185).
                if (gitLabUserService.isErased(listed.lookup(), providerId)) continue;
                User user = gitLabUserService.findOrCreateUser(listed.lookup(), providerId);
                // An erasure admitted after the first check leaves no mirror row to store: still an erased person.
                if (user == null && gitLabUserService.isErased(listed.lookup(), providerId)) continue;
                if (user == null) {
                    log.warn("Skipped team membership changes: reason=userNotResolved, teamSlug={}", team.getSlug());
                    return new MemberSync(0, Listing.INCOMPLETE);
                }
                listedUsers.put(user, listed);
            }
            Map<Long, TeamMembership> existingMemberships = team.getMemberships().stream()
                    .collect(Collectors.toMap(tm -> tm.getUser().getId(), tm -> tm));
            Set<Long> syncedMemberIds = new HashSet<>();
            listedUsers.forEach((user, listed) -> {
                syncedMemberIds.add(user.getId());
                applyMembership(
                        team,
                        user,
                        Objects.requireNonNull(listed.role()),
                        listed.nativeRole(),
                        evidence.map(e -> e.source(listed.nativeId(), listed.nativeRole(), false))
                                .orElse(null),
                        existingMemberships);
            });
            // A project collaborator the subgroup does not list directly, such as a student, is a
            // member too. Read in this transaction, so a failed read changes nothing rather than
            // dropping them as stale. Collaborator rows change only from the owning scope's
            // complete project listing, so a failed collaborator sync leaves its last complete
            // answer in place rather than an empty one.
            for (User collaborator : collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                    groupFullPath, teamNativeId, providerId, TEAM_COLLABORATOR_PERMISSIONS)) {
                if (syncedMemberIds.add(collaborator.getId())) {
                    applyMembership(
                            team,
                            collaborator,
                            TeamMembership.Role.MEMBER,
                            null,
                            new GitLabMembershipEvidence.Source("PROJECT", null, null),
                            existingMemberships);
                }
            }
            removeStaleTeamMemberships(team, syncedMemberIds);
            evidence.ifPresent(read -> replaceInherited(team, providerId, read));
            return new MemberSync(syncedMemberIds.size(), Listing.COMPLETE);
        });
    }

    private void replaceInherited(Team team, long providerId, GitLabMembershipEvidence evidence) {
        var grants = new HashMap<Long, GitLabMembershipEvidence.Grant>();
        for (var entry : evidence.inherited().entrySet()) {
            var grant = entry.getValue();
            if (mapAccessLevel(grant.role()) == null || gitLabUserService.isErased(grant.user(), providerId)) continue;
            var user = gitLabUserService.findOrCreateUser(grant.user(), providerId);
            if (user == null) return;
            grants.put(user.getId(), grant);
        }
        teamRepository.clearInherited(team.getId());
        grants.forEach((userId, grant) ->
                teamRepository.insertInherited(team.getId(), userId, grant.role(), grant.groupId(), grant.expiresAt()));
    }

    /**
     * The people the group at {@code groupFullPath} grants access itself
     * ({@link GitLabGroupMemberResponse#TEAM_RELATIONS}), each once and only when the access level is a team role,
     * read with the scope's own credential. Empty unless GitLab listed the group completely and every entry
     * readably. Only reads.
     *
     * <p>The ID of this group is not known here. GitLab answers for the project below it in the same request, so the
     * ID of the project shows that the group on this path is the one above it.
     *
     * @param projectPath the path of a project below the group
     * @param projectNativeId the ID that GitLab must give for that project on each page
     */
    public Optional<List<GitLabUserLookup>> listOwnGroupMembers(
            Long scopeId, String groupFullPath, String projectPath, long projectNativeId) {
        List<GitLabGroupMemberResponse> members = new ArrayList<>();
        var client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());
        var project = new ProjectBelow(projectPath, "gid://gitlab/Project/" + projectNativeId);
        if (fetchAllGroupMembers(client, scopeId, groupFullPath, null, project, members) != Listing.COMPLETE) {
            return Optional.empty();
        }
        return listedMembers(groupFullPath, members)
                .map(listed ->
                        listed.values().stream().map(ListedMember::lookup).toList());
    }

    /**
     * A group's own members that hold a team role, by native user id; empty when the listing is incomplete or an
     * entry is unreadable. A pending e-mail invitation names nobody and is skipped.
     */
    private Optional<Map<Long, ListedMember>> listedMembers(
            String groupFullPath, List<GitLabGroupMemberResponse> allMembers) {
        Map<Long, ListedMember> listedByNativeId = new HashMap<>();
        for (GitLabGroupMemberResponse member : allMembers) {
            if (member != null && member.isPendingInvitation()) {
                continue;
            }
            ListedMember listed = ListedMember.of(member);
            if (listed == null) {
                log.warn("Skipped team membership changes: reason=unreadableMember, groupPath={}", groupFullPath);
                return Optional.empty();
            }
            if (listed.role() != null) {
                listedByNativeId.merge(listed.nativeId(), listed, ListedMember::higher);
            }
        }
        return Optional.of(listedByNativeId);
    }

    /**
     * Fetches all group members via paginated GraphQL calls.
     * Runs OUTSIDE a transaction to avoid holding a DB connection during network I/O.
     *
     * @return whether the roster was complete, unreadable, or belonged to a different group
     */
    private Listing fetchAllGroupMembers(
            HttpGraphQlClient client,
            Long scopeId,
            String groupFullPath,
            @Nullable Long teamNativeId,
            @Nullable ProjectBelow project,
            List<GitLabGroupMemberResponse> allMembers) {
        String cursor = null;
        String previousCursor = null;
        int pageCount = 0;

        while (true) {
            pageCount++;
            if (pageCount >= MAX_PAGINATION_PAGES) {
                log.warn("Reached max pagination for members: groupPath={}", groupFullPath);
                return Listing.INCOMPLETE;
            }

            try {
                graphQlClientProvider.waitIfRateLimitLow(scopeId);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Listing.INCOMPLETE;
            }

            int pageSize = adaptPageSize(MEMBER_PAGE_SIZE, graphQlClientProvider.getRateLimitRemaining(scopeId));

            var request = client.documentName(GET_GROUP_MEMBERS_DOCUMENT)
                    .variable("fullPath", groupFullPath)
                    .variable("relations", GitLabGroupMemberResponse.TEAM_RELATIONS)
                    .variable("projectPath", project == null ? "" : project.path())
                    .variable("withProject", project != null)
                    .variable("first", pageSize)
                    .variable("after", cursor);
            ClientGraphQlResponse response = ScmGraphQlRead.execute(request);

            if (teamNativeId != null && response != null) {
                String groupId = response.field("group.id").getValue();
                if (groupId != null && !(GROUP_GLOBAL_ID_PREFIX + teamNativeId).equals(groupId)) {
                    log.warn("Stopped team sync: reason=groupChanged, groupPath={}", groupFullPath);
                    return Listing.GROUP_CHANGED;
                }
                if (groupId == null && response.field("group").getValue() != null) {
                    log.warn("Stopped team sync: reason=missingGroupId, groupPath={}", groupFullPath);
                    return Listing.GROUP_CHANGED;
                }
            }

            var handleResult = responseHandler.handle(response, "team members for " + groupFullPath, log);
            if (handleResult.action() == GitLabGraphQlResponseHandler.HandleResult.Action.ABORT) {
                return Listing.INCOMPLETE;
            }
            // A page with field errors, such as a member whose access level is missing, does not
            // say who holds which role; none of it is applied.
            if (!Objects.requireNonNull(response).getErrors().isEmpty()) {
                log.warn("Stopped team member sync: reason=fieldErrors, groupPath={}", groupFullPath);
                return Listing.INCOMPLETE;
            }
            if (project != null
                    && !project.globalId().equals(response.field("project.id").getValue())) {
                log.warn("Stopped team member sync: reason=notTheGroupOfTheProject, groupPath={}", groupFullPath);
                return Listing.INCOMPLETE;
            }
            if (!responseHandler.isWholePage(response, "group.groupMembers")) {
                log.warn("Stopped team member sync: reason=pageNotWhole, groupPath={}", groupFullPath);
                return Listing.INCOMPLETE;
            }

            allMembers.addAll(response.field("group.groupMembers.nodes").toEntityList(GitLabGroupMemberResponse.class));

            GitLabPageInfo memberPageInfo = Objects.requireNonNull(
                    response.field("group.groupMembers.pageInfo").toEntity(GitLabPageInfo.class));
            if (!memberPageInfo.hasNextPage()) {
                return Listing.COMPLETE;
            }

            cursor = memberPageInfo.endCursor();
            if (cursor == null) {
                log.warn(
                        "Member pagination cursor is null despite hasNextPage=true: groupPath={}, page={}",
                        groupFullPath,
                        pageCount);
                return Listing.INCOMPLETE;
            }
            if (responseHandler.isPaginationLoop(cursor, previousCursor, "team members for " + groupFullPath, log)) {
                return Listing.INCOMPLETE;
            }
            previousCursor = cursor;

            throttle();
        }
    }

    private void applyMembership(
            Team team,
            User user,
            TeamMembership.Role role,
            @Nullable String nativeRole,
            GitLabMembershipEvidence.@Nullable Source source,
            Map<Long, TeamMembership> existingMemberships) {
        TeamMembership existing = existingMemberships.get(user.getId());
        TeamMembership membership = existing == null ? new TeamMembership(team, user, role) : existing;
        membership.setRole(role);
        membership.setNativeRole(nativeRole);
        membership.setMembershipOrigin(source == null ? null : source.origin());
        membership.setGrantedByGroupId(source == null ? null : source.groupId());
        membership.setExpiresAt(source == null ? null : source.expiresAt());
        if (existing == null) teamMembershipRepository.save(membership);
    }

    /**
     * One member entry GitLab listed with a readable user id, username and access level.
     *
     * @param nativeId the user's numeric GitLab id
     * @param user     the listed user
     * @param role     the team role the access level grants; null for no or minimal access, which is no membership
     */
    private record ListedMember(
            long nativeId,
            GitLabMemberUser user,
            String nativeRole,
            @Nullable Integer level,
            TeamMembership.@Nullable Role role) {

        /** The entry, or null when it does not say who the member is or what access they hold. */
        static @Nullable ListedMember of(@Nullable GitLabGroupMemberResponse member) {
            GitLabMemberUser user = member == null ? null : member.user();
            GitLabAccessLevel accessLevel = member == null ? null : member.accessLevel();
            String level = accessLevel == null ? null : accessLevel.stringValue();
            if (user == null || user.id() == null || user.username() == null || level == null) {
                return null;
            }
            try {
                return new ListedMember(
                        extractNumericId(user.id()),
                        user,
                        level,
                        Objects.requireNonNull(accessLevel).integerValue(),
                        mapAccessLevel(level));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        /** A user listed twice holds the higher role. */
        ListedMember higher(ListedMember other) {
            if (level != null && other.level != null && role == other.role) return other.level > level ? other : this;
            return other.role == TeamMembership.Role.MAINTAINER ? other : this;
        }

        GitLabUserLookup lookup() {
            return GitLabUserLookup.of(
                    user.id(), user.username(), user.name(), user.avatarUrl(), user.webUrl(), user.bot());
        }
    }

    /**
     * Maps GitLab access level string to TeamMembership.Role.
     * <p>
     * Returns null for access levels that should be skipped.
     */
    public static TeamMembership.@Nullable Role mapAccessLevel(@Nullable String accessLevel) {
        if (accessLevel == null) {
            return TeamMembership.Role.MEMBER;
        }
        return switch (accessLevel.toUpperCase(Locale.ROOT)) {
            case "NO_ACCESS", "MINIMAL_ACCESS" -> null;
            case "GUEST", "PLANNER", "REPORTER", "DEVELOPER" -> TeamMembership.Role.MEMBER;
            case "MAINTAINER", "OWNER", "ADMIN" -> TeamMembership.Role.MAINTAINER;
            default -> {
                log.warn("Unknown GitLab access level '{}', using MEMBER as default", accessLevel);
                yield TeamMembership.Role.MEMBER;
            }
        };
    }

    private void removeStaleTeamMemberships(Team team, Set<Long> syncedMemberIds) {
        int removed = 0;
        for (TeamMembership membership : new HashSet<>(team.getMemberships())) {
            if (!syncedMemberIds.contains(membership.getUser().getId())) {
                team.removeMembership(membership);
                removed++;
            }
        }
        if (removed > 0) {
            log.debug("Removed stale memberships: teamSlug={}, count={}", team.getSlug(), removed);
        }
    }

    // Phase D: Sync Team-Repo Permissions

    private int syncTeamRepoPermissions(SourceGrant grant, Long teamNativeId, String groupFullPath, Long providerId) {
        return sourceWrites.write(grant, () -> {
            Team team = teamRepository
                    .findByNativeIdAndProviderId(teamNativeId, providerId)
                    .orElseThrow(() -> new IllegalStateException("Team not found: teamNativeId=" + teamNativeId));

            List<Repository> repos =
                    repositoryRepository.findAllByOrganizationAndProvider(groupFullPath, teamNativeId, providerId);

            if (repos.isEmpty()) {
                return 0;
            }

            Set<Long> freshRepoIds = repos.stream().map(Repository::getId).collect(Collectors.toSet());

            // Remove stale permissions (repos no longer in this group)
            team.getRepoPermissions()
                    .removeIf(p -> !freshRepoIds.contains(p.getRepository().getId()));

            // Add or update permissions
            Set<Long> existingRepoIds = team.getRepoPermissions().stream()
                    .map(p -> p.getRepository().getId())
                    .collect(Collectors.toSet());

            for (Repository repo : repos) {
                if (!existingRepoIds.contains(repo.getId())) {
                    team.addRepoPermission(
                            new TeamRepositoryPermission(team, repo, TeamRepositoryPermission.PermissionLevel.WRITE));
                }
            }

            teamRepository.save(team);

            log.debug(
                    "Synced repo permissions: teamSlug={}, repos={}",
                    team.getSlug(),
                    team.getRepoPermissions().size());
            return team.getRepoPermissions().size();
        });
    }

    // Phase E: Cleanup

    private void removeDeletedTeams(
            SourceGrant grant, Organization organization, String groupFullPath, Set<Long> listedNativeIds) {
        Long organizationId = Objects.requireNonNull(organization.getId());
        Long providerId = organization.getProviderId();
        sourceWrites.write(grant, () -> {
            List<Team> existingTeams = teamRepository.findAllByOrganizationIdAndProviderId(organizationId, providerId);
            // During a long sync the group can get another path, and another group can get this one. The check comes
            // after the read: a change between the two is seen here, and a later one cannot change what was read.
            if (organizationLinkService
                    .groupWriteProviderId(grant.workspaceId(), groupFullPath)
                    .filter(providerId::equals)
                    .isEmpty()) {
                return null;
            }
            int removed = 0;
            for (Team team : existingTeams) {
                if (!listedNativeIds.contains(team.getNativeId())) {
                    teamProcessor.delete(team.getNativeId(), team.getProviderId());
                    removed++;
                }
            }

            if (removed > 0) {
                log.info("Removed stale teams: groupPath={}, count={}", groupFullPath, removed);
            }
            return null;
        });
    }

    private void throttle() {
        try {
            Thread.sleep(gitLabProperties.paginationThrottle().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * The group GitLab reports under {@code groupNativeId} to the workspace's own credential, whatever path it has now;
     * empty when GitLab reports none. Only reads; a response GitLab could not give throws, so a caller can retry.
     */
    public Optional<GitLabDescendantGroupResponse> fetchGroup(Long scopeId, long groupNativeId) {
        String globalId = GROUP_GLOBAL_ID_PREFIX + groupNativeId;
        ClientGraphQlResponse response =
                query(scopeId, GET_GROUPS_BY_IDS_DOCUMENT, Map.of("ids", List.of(globalId)), "group " + groupNativeId);
        if (response.field("groups.nodes").getValue() == null) {
            throw new GitLabSyncException("GitLab did not list group " + groupNativeId);
        }
        List<GitLabDescendantGroupResponse> groups =
                response.field("groups.nodes").toEntityList(GitLabDescendantGroupResponse.class);
        return groups.stream().filter(group -> globalId.equals(group.id())).findFirst();
    }

    /**
     * Reads the connected group by its ID and stores the path that it has now, which every other read of the group
     * names. When GitLab does not list the group, the stored path stays. It also stays while GitLab refuses the token:
     * then each read only repeats the refusal, and the next sync after the token works again reads the path.
     *
     * @return whether another path was stored before
     */
    public boolean refreshGroupPath(long scopeId) {
        ActiveConnection source =
                organizationLinkService.connectedGroup(scopeId).orElse(null);
        if (source == null || source.has(ConnectionProblemType.CREDENTIAL_REFUSED)) return false;
        return GroupFacts.groupOf(source)
                .flatMap(groupId -> fetchGroup(scopeId, groupId))
                .map(GitLabDescendantGroupResponse::fullPath)
                .map(path -> organizationLinkService.storeGroupPath(scopeId, source.fencingToken(), path))
                .orElse(false);
    }

    /**
     * What GitLab reports about {@code userNativeId}'s membership of the group at {@code groupFullPath}, which must still
     * be the group {@code groupNativeId}: one entry per relation GitLab counts, read as the connected group's roster
     * ({@code effective}) or a team's, none when the user is not a member. Empty
     * when GitLab reports no such group, which proves nothing about the membership. Only reads; a response GitLab could
     * not give throws, so a caller can retry.
     */
    public Optional<List<GitLabGroupMemberResponse>> fetchMembership(
            Long scopeId, String groupFullPath, long groupNativeId, long userNativeId, boolean effective) {
        String userGlobalId = USER_GLOBAL_ID_PREFIX + userNativeId;
        ClientGraphQlResponse response = query(
                scopeId,
                GET_GROUP_MEMBER_DOCUMENT,
                Map.of(
                        "fullPath",
                        groupFullPath,
                        "userIds",
                        List.of(userGlobalId),
                        "relations",
                        effective
                                ? GitLabGroupMemberResponse.EFFECTIVE_RELATIONS
                                : GitLabGroupMemberResponse.TEAM_RELATIONS),
                "membership in group " + groupNativeId);
        String groupId = response.field("group.id").getValue();
        if (!(GROUP_GLOBAL_ID_PREFIX + groupNativeId).equals(groupId)) {
            return Optional.empty();
        }
        if (response.field("group.groupMembers.nodes").getValue() == null) {
            throw new GitLabSyncException("GitLab did not list members for " + groupFullPath);
        }
        List<GitLabGroupMemberResponse> members =
                response.field("group.groupMembers.nodes").toEntityList(GitLabGroupMemberResponse.class);
        // Only an empty list proves no membership; an entry that cannot be read may be this user's.
        if (!members.stream().allMatch(GitLabTeamSyncService::isReadable)) {
            throw new GitLabSyncException("GitLab listed an unreadable member for " + groupFullPath);
        }
        return Optional.of(members.stream()
                .filter(member -> userGlobalId.equals(
                        Objects.requireNonNull(member.user()).id()))
                .toList());
    }

    private static boolean isReadable(GitLabGroupMemberResponse member) {
        GitLabGroupMemberResponse.GitLabMemberUser user = member.user();
        GitLabGroupMemberResponse.GitLabAccessLevel level = member.accessLevel();
        return user != null
                && user.id() != null
                && level != null
                && level.integerValue() != null
                && level.stringValue() != null;
    }

    private ClientGraphQlResponse query(Long scopeId, String document, Map<String, Object> variables, String context) {
        var request = graphQlClientProvider
                .forScope(scopeId, gitLabProperties.graphqlTimeout())
                .documentName(document);
        variables.forEach(request::variable);
        ClientGraphQlResponse response = ScmGraphQlRead.execute(request);
        // An errored field cannot prove a group or member absent.
        if (responseHandler.handle(response, context, log).action()
                        != GitLabGraphQlResponseHandler.HandleResult.Action.CONTINUE
                || !Objects.requireNonNull(response).getErrors().isEmpty()) {
            GitLabSyncException failure =
                    GitLabSyncException.unanswered("GitLab did not answer for " + context, response);
            throw failure;
        }
        return Objects.requireNonNull(response);
    }
}
