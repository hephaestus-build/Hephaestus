package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinLinkDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectJoinWorkspaceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a workspace admin does with team projects, how a signed-in person joins one through its link, and how a member
 * leaves it. Each change takes the workspace row first and then the team. A change that gives access reads the team
 * mentoring setting again under the workspace row. So a purge, a suspension and the setting turned off come before the
 * change or after it, never in the middle. A change that takes access away does not need team mentoring.
 * No change waits for another longer than the database's lock bound.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamProjectService {

    /** What joining a team means for every person, in the order the page states it. */
    private static final List<TeamProjectDisclosure> TEAM_DISCLOSURES = List.of(
            TeamProjectDisclosure.TEAM_HISTORY_IS_SHARED,
            TeamProjectDisclosure.TEAM_AI_RULE,
            TeamProjectDisclosure.PERSONAL_CONVERSATIONS_STAY_PRIVATE);

    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * The form of {@link #newToken}. A token of another form gets the join's one refusal before the slug is read: a 400
     * would answer a personal space's join route otherwise than a workspace that does not exist.
     */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final ProjectTeamJoinLinkRepository links;
    private final TeamJoinBlocks blocks;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final WorkspaceSummaryQuery summaries;
    private final WorkspaceMemberships workspaceMemberships;
    private final TeamProjectRoster roster;
    private final ConfigAuditPort audit;
    private final PrivacyJournal journal;
    private final PersonDataWriteFence personData;

    /** The teams, also while team mentoring is off: an admin can then still remove a team, a member or a join link. */
    @Transactional(readOnly = true)
    public OffsetPageDTO<TeamProjectDTO> list(long workspaceId, int page, int size) {
        var standing = teams.findStanding(workspaceId, PageRequest.of(page, size));
        var described = roster.describe(workspaceId, standing.getContent());
        return new OffsetPageDTO<>(described, page, size, standing.getTotalElements(), standing.getTotalPages());
    }

    /** The team the request key names, new or from an earlier call with the same name. */
    public TeamProjectDTO create(long workspaceId, String name, UUID requestKey) {
        holdForChange(workspaceId);
        boolean created = teams.insertIfAbsent(UUID.randomUUID(), workspaceId, name, requestKey) == 1;
        // A call with the same key that ran beside this one has committed by now: the insert waited for it.
        var team = teams.findByRequestKey(workspaceId, requestKey).orElseThrow();
        if (team.removed() || !team.name().equals(name)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "This request already created another team project. Reload and try again.");
        }
        if (created) {
            audit.record(ConfigAuditEntry.created(
                    ConfigAuditEntityType.TEAM_PROJECT, team.id(), workspaceId, new TeamProjectAuditSnapshot(name, 0)));
        }
        return roster.describe(workspaceId, List.of(new ProjectTeamRepository.Standing(team.id(), team.name())))
                .getFirst();
    }

    /**
     * Removes the team. The database removes its items and withdraws what it submitted, after it locked them all in id
     * order. A team that is removed already stays so.
     */
    public void remove(long workspaceId, UUID teamId) {
        holdForRemoval(workspaceId);
        var team = teams.lockForChange(workspaceId, teamId).orElseThrow(() -> teamNotFound(teamId));
        Map<String, Object> fact = Map.of("workspaceId", workspaceId, "teamId", teamId);
        if (team.getRemoved()) {
            // The reply to a repeated removal waits for the first one's recovery record too.
            journal.confirmPending(PrivacyJournalKind.TEAM_REMOVED, fact);
            return;
        }
        var before = new TeamProjectAuditSnapshot(team.getName(), memberCount(workspaceId, teamId));
        teams.removeIfStanding(workspaceId, teamId);
        // A removed team cannot be joined anyway; its link goes with it.
        links.deleteOfTeam(workspaceId, teamId);
        // A removed team takes no join, so its blocks guard nothing; they go with its links.
        blocks.deleteOfTeam(workspaceId, teamId);
        journal.record(PrivacyJournalKind.TEAM_REMOVED, fact);
        audit.record(ConfigAuditEntry.deleted(ConfigAuditEntityType.TEAM_PROJECT, teamId, workspaceId, before));
    }

    /**
     * Adds a current workspace member with an active account to the team. The locks go from the workspace over the
     * account and its membership to the team, so a leave, a removal and an erasure come before the join or after it.
     * Every refusal about the person is the same, so it tells nothing about an account.
     */
    public void addMember(long workspaceId, UUID teamId, long accountId) {
        holdForChange(workspaceId);
        if (!personData.holdForAccountRecordWrite(accountId) || !workspaceLocks.holdMember(workspaceId, accountId)) {
            throw new EntityNotFoundException("member", Long.toString(accountId));
        }
        var team = standingTeam(workspaceId, teamId);
        int before = memberCount(workspaceId, teamId);
        if (members.insertIfAbsent(UUID.randomUUID(), workspaceId, teamId, accountId) == 0) return;
        recordMembers(workspaceId, teamId, team.getName(), before, before + 1);
    }

    /**
     * Takes the account out of the team. An account that is not in the team stays out of it. Either way, a join
     * through a link of the team that exists now is refused to the account: only a new link lets it back.
     */
    public void removeMember(long workspaceId, UUID teamId, long accountId) {
        takeOut(workspaceId, teamId, accountId, true);
    }

    /**
     * The caller leaves the team by their own act, in the order of an admin's removal. It writes no audit row: the
     * staff audit trail names no student as actor. A caller who is not in the team stays out of it.
     */
    public void leave(long workspaceId, UUID teamId, long accountId) {
        takeOut(workspaceId, teamId, accountId, false);
    }

    private void takeOut(long workspaceId, UUID teamId, long accountId, boolean audited) {
        holdForRemoval(workspaceId);
        // The writers of the team's work lock the member before the team, so the removal does too. It takes the team's
        // key first, which a delete of the team waits for.
        if (members.holdTeamKey(workspaceId, teamId).isEmpty()) throw teamNotFound(teamId);
        var held = members.lockMember(workspaceId, teamId, accountId);
        var team = standingTeam(workspaceId, teamId);
        // Written under the team, which a join takes before it reads the blocks.
        if (audited) blocks.blockTeam(workspaceId, accountId, teamId);
        Map<String, Object> fact = Map.of("workspaceId", workspaceId, "teamId", teamId, "accountId", accountId);
        // No row was held: a join holds the whole team row, so one that started first committed before the key was
        // taken, and a later join waits for this removal and then reads its block.
        if (held.isEmpty()) {
            journal.confirmPending(PrivacyJournalKind.TEAM_MEMBER_REMOVED, fact);
            return;
        }
        int before = memberCount(workspaceId, teamId);
        members.deleteRow(workspaceId, held.getFirst());
        journal.record(PrivacyJournalKind.TEAM_MEMBER_REMOVED, fact);
        if (audited) recordMembers(workspaceId, teamId, team.getName(), before, before - 1);
    }

    /** The team's join link, which staff can read again, also while team mentoring is off: they can still revoke it. */
    @Transactional(readOnly = true)
    public TeamProjectJoinLinkDTO joinLink(long workspaceId, UUID teamId) {
        boolean onlyMembers = workspaceMemberships.membersFollowProviderRoster(workspaceId);
        return links.findOfTeam(workspaceId, teamId)
                .map(link -> link.toDTO(onlyMembers))
                .orElseThrow(() -> new EntityNotFoundException("join link", teamId.toString()));
    }

    /** A made or found join link, and whether this call made it. */
    public record MadeLink(TeamProjectJoinLinkDTO link, boolean created) {}

    /**
     * Makes the team's join link, or answers the one that works: a repeated call changes nothing. An expired link is
     * replaced by a new one.
     */
    public MadeLink createJoinLink(long workspaceId, UUID teamId) {
        holdForChange(workspaceId);
        var team = standingTeam(workspaceId, teamId);
        boolean created = links.insertUnlessLive(workspaceId, teamId, newToken()) == 1;
        var link = links.findOfTeam(workspaceId, teamId).orElseThrow();
        if (created) {
            int count = memberCount(workspaceId, teamId);
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.TEAM_PROJECT,
                    teamId,
                    workspaceId,
                    new TeamProjectAuditSnapshot(team.getName(), count),
                    new TeamProjectAuditSnapshot(team.getName(), count, link.createdAt())));
        }
        boolean onlyMembers = workspaceMemberships.membersFollowProviderRoster(workspaceId);
        return new MadeLink(link.toDTO(onlyMembers), created);
    }

    /** Ends the team's join link at commit. A join that holds the link finishes first. */
    public void revokeJoinLink(long workspaceId, UUID teamId) {
        holdForRemoval(workspaceId);
        var team = standingTeam(workspaceId, teamId);
        var link = links.findOfTeam(workspaceId, teamId);
        // An expired link goes too, but ending it changes nothing that anyone can do.
        if (links.deleteOfTeam(workspaceId, teamId) == 0 || link.isEmpty()) return;
        int count = memberCount(workspaceId, teamId);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.TEAM_PROJECT,
                teamId,
                workspaceId,
                new TeamProjectAuditSnapshot(team.getName(), count, link.get().createdAt()),
                new TeamProjectAuditSnapshot(team.getName(), count)));
    }

    /**
     * The team that the link leads to, its workspace, and what joining it means for the caller. It locks and writes
     * nothing. A caller who is not a current member of the workspace is told that joining makes them one; where the
     * workspace's members come from a provider roster, such a caller gets the refusal instead. A caller whom an admin
     * removed after the link was made gets the refusal too. The caller's account is checked at the join.
     */
    @Transactional(readOnly = true)
    public TeamProjectJoinPreviewDTO previewJoin(String workspaceSlug, long accountId, @Nullable String token) {
        if (token == null || !TOKEN.matcher(token).matches()) throw joinRefused();
        long workspaceId = workspaceIdOf(workspaceSlug);
        var workspace = workspaces
                .findById(workspaceId)
                .filter(found -> found.active() && found.features().teamMentorEnabled())
                .orElseThrow(TeamProjectService::joinRefused);
        UUID teamId = links.findTeamOfToken(workspaceId, token).orElseThrow(TeamProjectService::joinRefused);
        String name = teams.findStandingName(workspaceId, teamId).orElseThrow(TeamProjectService::joinRefused);
        boolean member = workspaceMemberships.activeRole(workspaceId, accountId).isPresent();
        if (!member && workspaceMemberships.membersFollowProviderRoster(workspaceId)) throw joinRefused();
        if (blocks.blocksLink(workspaceId, accountId, teamId)) throw joinRefused();
        return new TeamProjectJoinPreviewDTO(teamId, name, joinWorkspace(workspace), disclosures(!member));
    }

    /**
     * The caller joins the team that the link leads to, and the workspace too when they are not a current member of
     * it, in one transaction. The locks go from the workspace over the account and its membership to the team and the
     * link, in the order of an admin's add, and the link stays held until commit: a revoke, a removal, a leave and an
     * erasure come before the join or after it. A repeat answers the same team membership and writes nothing.
     *
     * <p>Every refusal is the same answer and writes nothing, so it tells nothing about the link, the team, the
     * workspace or the account. A person who is not a current member is refused where the workspace's members come
     * from a provider roster, because the next sync would remove them again. A person whom an admin removed from the
     * workspace or from the team is refused through every link that existed at the removal.
     */
    public TeamProjectJoinDTO join(String workspaceSlug, long accountId, @Nullable String token) {
        if (token == null || !TOKEN.matcher(token).matches()) throw joinRefused();
        long workspaceId = workspaceIdOf(workspaceSlug);
        // The workspace row is read only after its lock: an earlier read in this transaction would answer from the
        // persistence context, and miss a setting that was turned off while the join waited.
        if (!workspaceLocks.holdActive(workspaceId)) throw joinRefused();
        var workspace = workspaces
                .findById(workspaceId)
                .filter(found -> found.features().teamMentorEnabled())
                .orElseThrow(TeamProjectService::joinRefused);
        UUID teamId = links.findTeamOfToken(workspaceId, token).orElseThrow(TeamProjectService::joinRefused);
        if (!personData.holdForAccountRecordWrite(accountId)) throw joinRefused();
        boolean joinedWorkspace = false;
        if (!workspaceLocks.holdMember(workspaceId, accountId)) {
            if (workspaceMemberships.membersFollowProviderRoster(workspaceId)) throw joinRefused();
            joinedWorkspace = workspaceMemberships.joinByLink(workspaceId, accountId);
        }
        var team = teams.lockForJoin(workspaceId, teamId)
                .filter(held -> !held.getRemoved())
                .orElseThrow(TeamProjectService::joinRefused);
        if (links.holdLink(workspaceId, teamId, token).isEmpty()) throw joinRefused();
        if (blocks.blocksLink(workspaceId, accountId, teamId)) throw joinRefused();
        // The person's own act writes no team audit row: the trail names the admin who acted, never a member, and an
        // admin never reads a member's join time (data map).
        members.insertIfAbsent(UUID.randomUUID(), workspaceId, teamId, accountId);
        Instant joinedAt = members.findJoinedAt(workspaceId, teamId, accountId).orElseThrow();
        return new TeamProjectJoinDTO(
                teamId, team.getName(), joinWorkspace(workspace), joinedAt, disclosures(joinedWorkspace));
    }

    /** The id of the active team workspace with this slug, read as an id only; otherwise the refusal. */
    private long workspaceIdOf(String workspaceSlug) {
        return summaries.findActiveIdBySlug(workspaceSlug).orElseThrow(TeamProjectService::joinRefused);
    }

    private static TeamProjectJoinWorkspaceDTO joinWorkspace(WorkspaceQueries.ReviewWorkspace workspace) {
        return new TeamProjectJoinWorkspaceDTO(
                workspace.slug(), workspace.context().displayName());
    }

    private static List<TeamProjectDisclosure> disclosures(boolean joiningMakesAWorkspaceMember) {
        if (!joiningMakesAWorkspaceMember) return TEAM_DISCLOSURES;
        var disclosures = new ArrayList<TeamProjectDisclosure>();
        disclosures.add(TeamProjectDisclosure.JOINING_MAKES_YOU_A_WORKSPACE_MEMBER);
        disclosures.addAll(TEAM_DISCLOSURES);
        return List.copyOf(disclosures);
    }

    /** The one answer to every refused join or preview. It names no team, link or account. */
    private static EntityNotFoundException joinRefused() {
        return new EntityNotFoundException("This join link does not lead to a team project you can join.");
    }

    /** 32 random bytes, base64url without padding: 43 characters. */
    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private ProjectTeamRepository.Held standingTeam(long workspaceId, UUID teamId) {
        return teams.lockForChange(workspaceId, teamId)
                .filter(team -> !team.getRemoved())
                .orElseThrow(() -> teamNotFound(teamId));
    }

    private int memberCount(long workspaceId, UUID teamId) {
        return Math.toIntExact(members.countOfTeam(workspaceId, teamId));
    }

    private void recordMembers(long workspaceId, UUID teamId, String name, int before, int after) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.TEAM_PROJECT,
                teamId,
                workspaceId,
                new TeamProjectAuditSnapshot(name, before),
                new TeamProjectAuditSnapshot(name, after)));
    }

    private static EntityNotFoundException teamNotFound(UUID teamId) {
        return new EntityNotFoundException("team project", teamId.toString());
    }

    /** Taking access away needs no team mentoring: nobody stays in a team because the setting was turned off. */
    private void holdForRemoval(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw teamProjectsUnavailable();
    }

    private void holdForChange(long workspaceId) {
        holdForRemoval(workspaceId);
        // Read after the lock: the setting can have been turned off while this waited.
        requireTeamMentoring(workspaceId);
    }

    /** Refuses while team mentoring is off, for what gives access to a team or lets a client work with it. */
    public void requireTeamMentoring(long workspaceId) {
        if (!teamMentoring(workspaceId)) throw teamProjectsUnavailable();
    }

    private boolean teamMentoring(long workspaceId) {
        return workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
    }

    private static EntityNotFoundException teamProjectsUnavailable() {
        return new EntityNotFoundException("Team projects are not available in this workspace.");
    }
}
