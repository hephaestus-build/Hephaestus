package de.tum.cit.aet.hephaestus.work.scm.gitlab.team;

import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.MAX_PAGINATION_PAGES;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.adaptPageSize;
import static de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants.extractNumericId;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.work.scm.common.RepeatedOutage;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabDescendantGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabAccessLevel;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupMemberResponse.GitLabMemberUser;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabGroupResponse;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamMembershipListener;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamMembershipListener.TeamsSyncedEvent;
import java.util.ArrayList;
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
 * Incomplete listings retain memberships; {@link TeamMembershipListener} must know whether reconciliation is complete.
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
    private final @Nullable TeamMembershipListener teamMembershipListener;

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
            @Nullable TeamMembershipListener teamMembershipListener) {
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
        HttpGraphQlClient client = graphQlClientProvider.forScope(scopeId, gitLabProperties.graphqlTimeout());

        // Phase A: Fetch the root group itself, then its descendants. The root
        // team anchors the parent chain so staff members (inherited from the
        // root group down to every subgroup in GitLab's permission model) live
        // on the root, not duplicated into every child.
        Map<Long, Team> syncedTeamsByNativeId = new HashMap<>();
        Map<Long, Long> parentNativeIdByChildNativeId = new HashMap<>();
        Map<Long, String> teamFullPathsByNativeId = new HashMap<>();
        Set<Long> syncedNativeIds = new HashSet<>();

        Team rootTeam = fetchAndProcessRootGroup(
                client,
                grant,
                groupFullPath,
                groupId,
                providerId,
                syncedTeamsByNativeId,
                teamFullPathsByNativeId,
                syncedNativeIds);

        boolean descendantsComplete = fetchAndProcessDescendantGroups(
                client,
                grant,
                groupFullPath,
                groupId,
                providerId,
                syncedTeamsByNativeId,
                parentNativeIdByChildNativeId,
                teamFullPathsByNativeId,
                syncedNativeIds);
        // Only a whole graph proves a team or a parent link is gone: an unreadable root or a
        // partial descendant listing must not delete teams, clear parents, or reconcile
        // memberships.
        boolean graphComplete = rootTeam != null && descendantsComplete;

        int totalSynced = syncedTeamsByNativeId.size();
        log.info(
                "Phase A complete: groupPath={}, teamsFound={} (root={})",
                groupFullPath,
                totalSynced,
                rootTeam != null);

        if (totalSynced == 0) {
            log.info("No groups found for team sync: groupPath={}", groupFullPath);
            return Result.INCOMPLETE;
        }

        // Phase B: Resolve parent references
        resolveParentReferences(
                grant, syncedTeamsByNativeId, parentNativeIdByChildNativeId, groupFullPath, graphComplete);

        // Phase C: Sync members per team
        int totalMembers = 0;
        boolean membersComplete = true;
        var outage = new RepeatedOutage();
        for (Map.Entry<Long, Team> entry : RepeatedOutage.inRandomOrder(syncedTeamsByNativeId.entrySet())) {
            String fullPath = teamFullPathsByNativeId.get(entry.getKey());
            if (fullPath != null) {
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
                } catch (ConnectionEndedException e) {
                    throw e;
                } catch (Exception e) {
                    membersComplete = false;
                    log.warn(
                            "Failed to sync members for team: teamSlug={}, error={}",
                            entry.getValue().getSlug(),
                            e.getClass().getSimpleName());
                    outage.failed(e);
                    if (outage.endsThePass()) {
                        log.warn("Stopped team member sync: reason=twoFailedReadsInARow, groupPath={}", groupFullPath);
                        break;
                    }
                }
            } else {
                membersComplete = false;
            }
        }
        log.info("Phase C complete: groupPath={}, totalMembers={}", groupFullPath, totalMembers);

        // Phase D: Sync team-repo permissions
        int totalPermissions = 0;
        for (Map.Entry<Long, Team> entry : syncedTeamsByNativeId.entrySet()) {
            String fullPath = teamFullPathsByNativeId.get(entry.getKey());
            if (fullPath != null) {
                try {
                    int perms = syncTeamRepoPermissions(grant, entry.getKey(), fullPath, providerId);
                    totalPermissions += perms;
                } catch (ConnectionEndedException e) {
                    throw e;
                } catch (Exception e) {
                    log.warn(
                            "Failed to sync repo permissions for team: teamSlug={}, error={}",
                            entry.getValue().getSlug(),
                            e.getClass().getSimpleName());
                }
            }
        }
        log.info("Phase D complete: groupPath={}, totalPermissions={}", groupFullPath, totalPermissions);

        // Only listed teams can supply members to the add-only listener after an incomplete roster read.
        if (graphComplete) {
            removeDeletedTeams(grant, groupFullPath, syncedNativeIds, providerId);
        }

        // Phase G: Tell downstream consumers (e.g. workspace memberships) about the team graph.
        // Only fired when the whole graph was listed, and it says whether every team's members are
        // current: a team whose listing was incomplete kept old rows, which justify keeping someone
        // but not removing anyone else.
        boolean complete = graphComplete && membersComplete;
        if (graphComplete && teamMembershipListener != null) {
            try {
                teamMembershipListener.onTeamMembershipsSynced(
                        new TeamsSyncedEvent(scopeId, groupFullPath, providerId, complete));
            } catch (Exception e) {
                log.warn(
                        "Team membership listener failed for groupPath={}: error={}",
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
     * Fetches the root group metadata and upserts it as a Team so subgroups have
     * a real parent row to point at. A failure here is non-fatal: the root team
     * is a parity-with-GitHub enhancement, not a prerequisite for descendant
     * sync. Returns the persisted root Team, or {@code null} if unavailable.
     */
    @Nullable
    private Team fetchAndProcessRootGroup(
            HttpGraphQlClient client,
            SourceGrant grant,
            String groupFullPath,
            long groupId,
            long providerId,
            Map<Long, Team> syncedTeamsByNativeId,
            Map<Long, String> teamFullPathsByNativeId,
            Set<Long> syncedNativeIds) {
        long scopeId = grant.workspaceId();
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

        GitLabGroupResponse rootPayload =
                Objects.requireNonNull(response).field("group").toEntity(GitLabGroupResponse.class);
        if (rootPayload == null) {
            return null;
        }

        Team rootTeam =
                sourceWrites.write(grant, () -> teamProcessor.processRoot(rootPayload, groupFullPath, providerId));
        if (rootTeam == null) {
            return null;
        }

        long nativeId = rootTeam.getNativeId();
        syncedTeamsByNativeId.put(nativeId, rootTeam);
        teamFullPathsByNativeId.put(nativeId, groupFullPath);
        syncedNativeIds.add(nativeId);
        return rootTeam;
    }

    // Phase A: Fetch Descendant Groups

    private boolean fetchAndProcessDescendantGroups(
            HttpGraphQlClient client,
            SourceGrant grant,
            String groupFullPath,
            long groupId,
            long providerId,
            Map<Long, Team> syncedTeamsByNativeId,
            Map<Long, Long> parentNativeIdByChildNativeId,
            Map<Long, String> teamFullPathsByNativeId,
            Set<Long> syncedNativeIds) {
        long scopeId = grant.workspaceId();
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
                Long parentNativeId = parentNativeId(group);
                Team team = parentNativeId == null
                        ? null
                        : sourceWrites.write(grant, () -> teamProcessor.process(group, groupFullPath, providerId));
                if (team == null) {
                    log.warn(
                            "Stopped descendant group sync: reason=unreadableSubgroup, groupPath={}, subgroup={}",
                            groupFullPath,
                            group == null ? null : group.fullPath());
                    return false;
                }
                // Track parent for resolution in Phase B. The root group is synced as a Team too,
                // so first-level subgroups legitimately reference it as their parent.
                long nativeId = team.getNativeId();
                syncedTeamsByNativeId.put(nativeId, team);
                syncedNativeIds.add(nativeId);
                teamFullPathsByNativeId.put(nativeId, group.fullPath());
                parentNativeIdByChildNativeId.put(nativeId, parentNativeId);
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

    // Phase B: Resolve Parent References

    /**
     * Points each synced team at its parent's row. A parent this sync did not record is cleared only when
     * {@code graphComplete}; after a partial listing it may simply be on a page that was not read, so the
     * stored link stays.
     */
    void resolveParentReferences(
            SourceGrant grant,
            Map<Long, Team> syncedTeamsByNativeId,
            Map<Long, Long> parentNativeIdByChildNativeId,
            String groupFullPath,
            boolean graphComplete) {
        sourceWrites.write(grant, () -> {
            Map<Long, Team> managedTeams = new HashMap<>();
            for (Map.Entry<Long, Team> entry : syncedTeamsByNativeId.entrySet()) {
                teamRepository.findById(entry.getValue().getId()).ifPresent(t -> managedTeams.put(entry.getKey(), t));
            }

            Set<Team> changed = new HashSet<>();

            for (Map.Entry<Long, Team> entry : managedTeams.entrySet()) {
                Team child = entry.getValue();
                Long parentNativeId = parentNativeIdByChildNativeId.get(entry.getKey());

                Long correctParentId = null;
                if (parentNativeId != null) {
                    Team parent = managedTeams.get(parentNativeId);
                    if (parent != null) {
                        correctParentId = parent.getId();
                    } else {
                        log.warn(
                                "Parent team not found in sync: child={}, parentNativeId={}, graphComplete={}",
                                child.getSlug(),
                                parentNativeId,
                                graphComplete);
                        if (!graphComplete) {
                            continue;
                        }
                    }
                }

                if (!Objects.equals(correctParentId, child.getParentId())) {
                    child.setParentId(correctParentId);
                    changed.add(child);
                }
            }

            if (!changed.isEmpty()) {
                teamRepository.saveAll(changed);
                log.info("Resolved parent references: groupPath={}, updated={}", groupFullPath, changed.size());
            }
            return null;
        });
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
            Map<User, TeamMembership.Role> listedUsers = new LinkedHashMap<>();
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
                listedUsers.put(user, Objects.requireNonNull(listed.role()));
            }
            Map<Long, TeamMembership> existingMemberships = team.getMemberships().stream()
                    .collect(Collectors.toMap(tm -> tm.getUser().getId(), tm -> tm));
            Set<Long> syncedMemberIds = new HashSet<>();
            listedUsers.forEach((user, role) -> {
                syncedMemberIds.add(user.getId());
                applyMembership(team, user, role, existingMemberships);
            });
            // A project collaborator the subgroup does not list directly, such as a student, is a
            // member too. Read in this transaction, so a failed read changes nothing rather than
            // dropping them as stale. Collaborator rows change only from the owning scope's
            // complete project listing, so a failed collaborator sync leaves its last complete
            // answer in place rather than an empty one.
            for (User collaborator : collaboratorRepository.findCollaboratingUsersByOrganizationAndPermissions(
                    groupFullPath, teamNativeId, providerId, TEAM_COLLABORATOR_PERMISSIONS)) {
                if (syncedMemberIds.add(collaborator.getId())) {
                    applyMembership(team, collaborator, TeamMembership.Role.MEMBER, existingMemberships);
                }
            }
            removeStaleTeamMemberships(team, syncedMemberIds);
            return new MemberSync(syncedMemberIds.size(), Listing.COMPLETE);
        });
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
                    .variable("first", pageSize)
                    .variable("after", cursor);
            if (project != null) {
                request = request.variable("projectPath", project.path()).variable("withProject", true);
            }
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
            Team team, User user, TeamMembership.Role role, Map<Long, TeamMembership> existingMemberships) {
        TeamMembership existing = existingMemberships.get(user.getId());
        if (existing != null) {
            if (existing.getRole() != role) {
                existing.setRole(role);
                teamMembershipRepository.save(existing);
            }
        } else {
            teamMembershipRepository.save(new TeamMembership(team, user, role));
        }
    }

    /**
     * One member entry GitLab listed with a readable user id, username and access level.
     *
     * @param nativeId the user's numeric GitLab id
     * @param user     the listed user
     * @param role     the team role the access level grants; null for no or minimal access, which is no membership
     */
    private record ListedMember(long nativeId, GitLabMemberUser user, TeamMembership.@Nullable Role role) {

        /** The entry, or null when it does not say who the member is or what access they hold. */
        static @Nullable ListedMember of(@Nullable GitLabGroupMemberResponse member) {
            GitLabMemberUser user = member == null ? null : member.user();
            GitLabAccessLevel accessLevel = member == null ? null : member.accessLevel();
            String level = accessLevel == null ? null : accessLevel.stringValue();
            if (user == null || user.id() == null || user.username() == null || level == null) {
                return null;
            }
            try {
                return new ListedMember(extractNumericId(user.id()), user, mapAccessLevel(level));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        /** A user listed twice holds the higher role. */
        ListedMember higher(ListedMember other) {
            return other.role == TeamMembership.Role.MAINTAINER ? other : this;
        }

        GitLabUserLookup lookup() {
            return GitLabUserLookup.of(
                    user.id(), user.username(), user.name(), user.avatarUrl(), user.webUrl(), user.bot());
        }
    }

    /** The parent group's numeric id of a listed subgroup, or null when it is missing or not a group GID. */
    private static @Nullable Long parentNativeId(@Nullable GitLabDescendantGroupResponse group) {
        GitLabDescendantGroupResponse.ParentRef parent = group == null ? null : group.parent();
        if (parent == null || parent.id() == null || parent.fullPath() == null) {
            return null;
        }
        try {
            return extractNumericId(parent.id());
        } catch (IllegalArgumentException e) {
            return null;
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
            SourceGrant grant, String groupFullPath, Set<Long> syncedNativeIds, Long providerId) {
        sourceWrites.write(grant, () -> {
            List<Team> existingTeams =
                    teamRepository.findAllByOrganizationIgnoreCaseAndProviderId(groupFullPath, providerId);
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
                if (!syncedNativeIds.contains(team.getNativeId())) {
                    teamProcessor.delete(team.getNativeId(), providerId);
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
        SourceConnection source =
                organizationLinkService.connectedGroup(scopeId).orElse(null);
        if (source == null || source.groupId() == null || source.health().credentialRefused()) return false;
        return fetchGroup(scopeId, source.groupId())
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
