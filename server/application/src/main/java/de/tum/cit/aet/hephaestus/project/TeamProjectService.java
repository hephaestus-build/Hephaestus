package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.core.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.core.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinLinkDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectMemberDTO;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceNotFound;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What a workspace admin does with team projects, and how a person joins one through its link and leaves it. Each
 * change takes the workspace row first, reads the team mentoring setting again under it, and then takes the team: a
 * purge, a suspension and the setting turned off come before the change or after it, never in the middle. No change
 * waits for another longer than the database's lock bound.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamProjectService {

    private static final String UNNAMED = "Unnamed account";

    /** What joining means, in the order the page states it, for a person who is not a member of the workspace yet. */
    private static final List<TeamProjectDisclosure> FOR_A_NEWCOMER = List.of(TeamProjectDisclosure.values());

    /** What joining means for a person who is a member of the workspace already. */
    private static final List<TeamProjectDisclosure> FOR_A_MEMBER = FOR_A_NEWCOMER.stream()
            .filter(disclosure -> disclosure != TeamProjectDisclosure.JOINING_ADDS_WORKSPACE_MEMBERSHIP)
            .toList();

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final ProjectTeamJoinLinkRepository links;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final WorkspaceMemberships memberships;
    private final MembershipRoster roster;
    private final AccountReferenceService accounts;
    private final ConfigAuditPort audit;
    private final PrivacyJournal journal;
    private final PersonDataWriteFence personData;

    @Transactional(readOnly = true)
    public OffsetPageDTO<TeamProjectDTO> list(long workspaceId, int page, int size) {
        requireTeamMentoring(workspaceId);
        var standing = teams.findStanding(workspaceId, PageRequest.of(page, size));
        var described = describe(workspaceId, standing.getContent());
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
        return describe(workspaceId, List.of(new ProjectTeamRepository.Standing(team.id(), team.name())))
                .getFirst();
    }

    /**
     * Removes the team. The database removes its items and withdraws what it submitted, after it locked them all in id
     * order. A team that is removed already stays so.
     */
    public void remove(long workspaceId, UUID teamId) {
        holdForChange(workspaceId);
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
     * Takes the account out of the team. An account that is not in the team stays out of it.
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
        holdForChange(workspaceId);
        // The writers of the team's work lock the member before the team, so the removal does too. It takes the team's
        // key first, which a delete of the team waits for.
        if (members.holdTeamKey(workspaceId, teamId).isEmpty()) throw teamNotFound(teamId);
        var held = members.lockMember(workspaceId, teamId, accountId);
        var team = standingTeam(workspaceId, teamId);
        Map<String, Object> fact = Map.of("workspaceId", workspaceId, "teamId", teamId, "accountId", accountId);
        // No row was held: one that appeared since belongs to a later join, and its lock would come in the wrong order.
        if (held.isEmpty()) {
            journal.confirmPending(PrivacyJournalKind.TEAM_MEMBER_REMOVED, fact);
            return;
        }
        int before = memberCount(workspaceId, teamId);
        members.deleteRow(workspaceId, held.getFirst());
        journal.record(PrivacyJournalKind.TEAM_MEMBER_REMOVED, fact);
        if (audited) recordMembers(workspaceId, teamId, team.getName(), before, before - 1);
    }

    /** The team's join link, which staff can read again, also after it expired. */
    @Transactional(readOnly = true)
    public TeamProjectJoinLinkDTO joinLink(long workspaceId, UUID teamId) {
        requireTeamMentoring(workspaceId);
        return links.findOfTeam(workspaceId, teamId)
                .map(TeamProjectService::linkOf)
                .orElseThrow(() -> new EntityNotFoundException("join link", teamId.toString()));
    }

    /** A made or found join link, and whether this call made it. */
    public record MadeLink(TeamProjectJoinLinkDTO link, boolean created) {}

    /**
     * Makes the team's join link, which stops working at {@code expiresAt} unless that is null, or answers the link the
     * team has: a repeated call changes nothing, also its expiry. An expired link stays the team's link until staff
     * revoke it.
     */
    public MadeLink createJoinLink(long workspaceId, UUID teamId, @Nullable Instant expiresAt) {
        holdForChange(workspaceId);
        var team = standingTeam(workspaceId, teamId);
        boolean created = links.insertIfAbsent(workspaceId, teamId, newToken(), expiresAt) == 1;
        var link = links.findOfTeam(workspaceId, teamId).orElseThrow();
        if (created) {
            int count = memberCount(workspaceId, teamId);
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.TEAM_PROJECT,
                    teamId,
                    workspaceId,
                    new TeamProjectAuditSnapshot(team.getName(), count),
                    new TeamProjectAuditSnapshot(team.getName(), count, link.createdAt(), link.expiresAt())));
        }
        return new MadeLink(linkOf(link), created);
    }

    /** Ends the team's join link at commit. A join that holds the link finishes first. */
    public void revokeJoinLink(long workspaceId, UUID teamId) {
        holdForChange(workspaceId);
        var team = standingTeam(workspaceId, teamId);
        var link = links.findOfTeam(workspaceId, teamId);
        if (link.isEmpty() || links.deleteOfTeam(workspaceId, teamId) == 0) return;
        int count = memberCount(workspaceId, teamId);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.TEAM_PROJECT,
                teamId,
                workspaceId,
                new TeamProjectAuditSnapshot(
                        team.getName(), count, link.get().createdAt(), link.get().expiresAt()),
                new TeamProjectAuditSnapshot(team.getName(), count)));
    }

    private static TeamProjectJoinLinkDTO linkOf(ProjectTeamJoinLinkRepository.Link link) {
        return new TeamProjectJoinLinkDTO(link.token(), link.createdAt(), link.expiresAt());
    }

    /**
     * The team that the link leads to, and what joining it means for the caller. It locks and writes nothing. The
     * caller's own standing is checked at the join: a person whom the join refuses can still see where the link leads.
     */
    @Transactional(readOnly = true)
    public TeamProjectJoinPreviewDTO previewJoin(long workspaceId, long accountId, String token) {
        String slug = slugIfTeamMentoring(workspaceId);
        UUID teamId = links.findTeamOfToken(workspaceId, token).orElseThrow(() -> joinRefused(slug));
        String name = teams.findStandingName(workspaceId, teamId).orElseThrow(() -> joinRefused(slug));
        boolean member = memberships.activeRole(workspaceId, accountId).isPresent();
        return new TeamProjectJoinPreviewDTO(teamId, name, member ? FOR_A_MEMBER : FOR_A_NEWCOMER);
    }

    /**
     * The caller joins the team that the link leads to. A caller who is not a member of the workspace becomes a
     * {@code MEMBER} first, through the roster admission that every admission without a provider uses: it never makes a
     * staff role, never changes a role, and refuses a person whose membership ended, by their own act or an admin's.
     * Both memberships commit together or neither does.
     *
     * <p>The locks go as in an admin's add, but the workspace row is taken exclusively, as every roster change takes
     * it: from the workspace over the account and its membership to the team, and the link is held until commit so
     * that a revoke comes before the join or after it. A repeat answers the same team membership and writes nothing.
     * Every refusal is the answer to a workspace that does not exist, which a person who is not a member also gets on
     * every other route of the workspace, so it tells nothing about the link, the team, the account or the workspace.
     */
    public TeamProjectJoinDTO join(long workspaceId, long accountId, String token) {
        String slug = slugIfTeamMentoring(workspaceId);
        // Before any lock: a token that leads nowhere takes no lock that others wait for.
        UUID teamId = links.findTeamOfToken(workspaceId, token).orElseThrow(() -> joinRefused(slug));
        // Read the setting again after the lock: it can have been turned off while this waited.
        if (!workspaceLocks.lockActive(workspaceId) || !teamMentoring(workspaceId)) throw joinRefused(slug);
        if (!personData.holdForAccountRecordWrite(accountId)) throw joinRefused(slug);
        boolean admitted = !workspaceLocks.holdMember(workspaceId, accountId);
        if (admitted && !roster.ensureMember(workspaceId, accountId)) throw joinRefused(slug);
        var team = teams.lockForChange(workspaceId, teamId)
                .filter(held -> !held.getRemoved())
                .orElseThrow(() -> joinRefused(slug));
        if (links.holdLink(workspaceId, teamId, token).isEmpty()) throw joinRefused(slug);
        members.insertIfAbsent(UUID.randomUUID(), workspaceId, teamId, accountId);
        Instant joinedAt = members.findJoinedAt(workspaceId, teamId, accountId).orElseThrow();
        return new TeamProjectJoinDTO(teamId, team.getName(), joinedAt, admitted ? FOR_A_NEWCOMER : FOR_A_MEMBER);
    }

    /** The workspace's slug while team mentoring is on in it; otherwise the join's one refusal. */
    private String slugIfTeamMentoring(long workspaceId) {
        var workspace = workspaces.findById(workspaceId).orElseThrow(TeamProjectService::teamProjectsUnavailable);
        if (!workspace.features().teamMentorEnabled()) throw joinRefused(workspace.slug());
        return workspace.slug();
    }

    /** The one answer to every refused join or preview. It names no team, link or account. */
    private static EntityNotFoundException joinRefused(String slug) {
        return WorkspaceNotFound.of(slug);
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

    private void holdForChange(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw teamProjectsUnavailable();
        // Read after the lock: the setting can have been turned off while this waited.
        requireTeamMentoring(workspaceId);
    }

    private void requireTeamMentoring(long workspaceId) {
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

    private List<TeamProjectDTO> describe(long workspaceId, List<ProjectTeamRepository.Standing> standing) {
        if (standing.isEmpty()) return List.of();
        var rows = members.findOfTeams(
                workspaceId,
                standing.stream().map(ProjectTeamRepository.Standing::id).toList());
        var references = accounts.references(
                workspaceId,
                rows.stream()
                        .map(ProjectTeamMemberRepository.TeamAccount::accountId)
                        .distinct()
                        .toList());
        var byTeam = rows.stream()
                .collect(Collectors.groupingBy(
                        ProjectTeamMemberRepository.TeamAccount::teamId,
                        Collectors.mapping(
                                row -> member(row.accountId(), references.get(row.accountId())), Collectors.toList())));
        var order = Comparator.comparing(TeamProjectMemberDTO::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparingLong(TeamProjectMemberDTO::accountId);
        return standing.stream()
                .map(team -> new TeamProjectDTO(
                        team.id(),
                        team.name(),
                        byTeam.getOrDefault(team.id(), List.of()).stream()
                                .sorted(order)
                                .toList()))
                .toList();
    }

    private static TeamProjectMemberDTO member(long accountId, @Nullable AccountRefDTO account) {
        if (account == null) return new TeamProjectMemberDTO(accountId, UNNAMED, null, null);
        String name = text(account.displayName());
        String login = null;
        for (var identity : account.identities()) {
            if (name == null) name = text(identity.displayName());
            if (login == null) login = text(identity.login());
        }
        return new TeamProjectMemberDTO(
                accountId,
                Objects.requireNonNullElse(name, Objects.requireNonNullElse(login, UNNAMED)),
                login,
                account.avatarUrl());
    }

    private static @Nullable String text(@Nullable String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
