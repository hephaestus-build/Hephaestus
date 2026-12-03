package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinDTO;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectJoinPreviewDTO;
import de.tum.cit.aet.hephaestus.workspace.context.WorkspaceNotFound;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A person's own join of a team project through its link: what the link leads to, and the join. A person who is not a
 * member of the workspace reaches both (WorkspaceContextFilter), and the join makes them one. Every refusal is the
 * answer to a workspace that does not exist, which such a person also gets on every other route of the workspace, so
 * it tells nothing about the link, the team, the account or the workspace.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamProjectJoinService {

    /** What joining means, in the order the page states it, for a person who is not a member of the workspace yet. */
    private static final List<TeamProjectDisclosure> FOR_A_NEWCOMER = List.of(TeamProjectDisclosure.values());

    /** What joining means for a person who is a member of the workspace already. */
    private static final List<TeamProjectDisclosure> FOR_A_MEMBER = FOR_A_NEWCOMER.stream()
            .filter(disclosure -> disclosure != TeamProjectDisclosure.JOINING_ADDS_WORKSPACE_MEMBERSHIP)
            .toList();

    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final ProjectTeamJoinLinkRepository links;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final WorkspaceMemberships memberships;
    private final MembershipRoster roster;
    private final PersonDataWriteFence personData;

    /**
     * The team that the link leads to, and what joining it means for the caller. It locks and writes nothing. The
     * caller's own standing is checked at the join: a person whom the join refuses can still see where the link leads.
     */
    @Transactional(readOnly = true)
    public TeamProjectJoinPreviewDTO previewJoin(long workspaceId, long accountId, String token) {
        String slug = slugWhileTeamMentoring(workspaceId);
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
     * it; a shared hold first would deadlock two joins that both then take it exclusively. From the workspace the locks
     * go over the account and its membership to the team, and the link is held until commit, so that a revoke comes
     * before the join or after it. A repeat answers the same team membership and writes nothing.
     */
    public TeamProjectJoinDTO join(long workspaceId, long accountId, String token) {
        String slug = slugWhileTeamMentoring(workspaceId);
        // Before any lock: a token that leads nowhere takes no lock that others wait for.
        UUID teamId = links.findTeamOfToken(workspaceId, token).orElseThrow(() -> joinRefused(slug));
        if (workspaceLocks.lock(workspaceId).isEmpty() || !workspaceLocks.holdActive(workspaceId)) {
            throw joinRefused(slug);
        }
        // Read the setting again under the lock: it can have been turned off while this waited.
        slugWhileTeamMentoring(workspaceId);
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
    private String slugWhileTeamMentoring(long workspaceId) {
        var workspace = workspaces
                .findById(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        if (!workspace.features().teamMentorEnabled()) throw joinRefused(workspace.slug());
        return workspace.slug();
    }

    /** The one answer to every refused join or preview. It names no team, link or account. */
    private static EntityNotFoundException joinRefused(String slug) {
        return WorkspaceNotFound.of(slug);
    }
}
