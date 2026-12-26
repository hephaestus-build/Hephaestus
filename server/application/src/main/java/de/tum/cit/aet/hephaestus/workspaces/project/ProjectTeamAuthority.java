package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamDecisionRepository.DecisionVersion;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamRecords;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ProjectTeamAuthority implements ProjectTeams, ProjectTeamRecords {
    private final WorkspaceMemberships workspaceMembers;
    private final ProjectTeamMemberRepository members;
    private final ProjectTeamRepository projectTeams;
    private final TeamDecisionRepository decisions;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Member> lockCurrentMembers(long workspaceId, UUID teamId) {
        // Three statements, in this order: a delete of the team waits at the first, or came before it.
        members.holdTeamKey(workspaceId, teamId);
        var locked = members.lockMembersOfTeam(workspaceId, teamId);
        if (members.holdStandingTeam(workspaceId, teamId).isEmpty()) return List.of();
        return locked.stream()
                .filter(row -> isInWorkspace(workspaceId, row.getAccountId()))
                .map(row -> new Member(row.getAccountId(), row.getJoinedAt()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryHoldKey(long workspaceId, UUID teamId) {
        return !members.tryHoldTeamKey(workspaceId, teamId).isEmpty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockCurrentMember(long workspaceId, UUID teamId, long accountId) {
        return holdMember(workspaceId, teamId, accountId).isPresent();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Instant> lockCurrentMemberSince(long workspaceId, UUID teamId, long accountId) {
        return holdMember(workspaceId, teamId, accountId);
    }

    private Optional<Instant> holdMember(long workspaceId, UUID teamId, long accountId) {
        // Three statements, in this order: a delete of the team waits at the first, or came before it.
        members.holdTeamKey(workspaceId, teamId);
        var joined = members.shareMember(workspaceId, teamId, accountId);
        if (joined.isEmpty() || members.holdStandingTeam(workspaceId, teamId).isEmpty()) return Optional.empty();
        return isInWorkspace(workspaceId, accountId) ? joined : Optional.empty();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Hold> hold(long workspaceId, UUID teamId) {
        return members.holdTeam(workspaceId, teamId).map(ProjectTeamAuthority::held);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Hold> tryHold(long workspaceId, UUID teamId) {
        return members.tryHoldTeam(workspaceId, teamId).map(ProjectTeamAuthority::held);
    }

    private static Hold held(boolean removed) {
        return removed ? Hold.REMOVED : Hold.STANDING;
    }

    @Override
    public List<Long> currentMemberAccounts(long workspaceId, UUID teamId) {
        return members.findStandingTeamAccounts(workspaceId, teamId).stream()
                .filter(account -> isInWorkspace(workspaceId, account))
                .toList();
    }

    @Override
    public boolean isCurrentMember(long workspaceId, UUID teamId, long accountId) {
        // Both memberships are read now: the authority does not rest on the rows having been cleaned up.
        return isInWorkspace(workspaceId, accountId)
                && members.existsStandingTeamMember(workspaceId, teamId, accountId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForChange(long workspaceId, UUID teamId) {
        return projectTeams
                .lockForChange(workspaceId, teamId)
                .filter(team -> !team.getRemoved())
                .isPresent();
    }

    @Override
    public boolean isStandingTeam(long workspaceId, UUID teamId) {
        return projectTeams.existsByIdAndWorkspaceIdAndRemovedAtIsNull(teamId, workspaceId);
    }

    @Override
    public Set<UUID> currentTeams(long workspaceId, long accountId) {
        if (!isInWorkspace(workspaceId, accountId)) return Set.of();
        return Set.copyOf(members.findStandingTeamIdsOfMember(workspaceId, accountId));
    }

    @Override
    public Set<UUID> latestDecisions(long workspaceId, UUID teamId, Collection<UUID> recordIds) {
        if (recordIds.isEmpty()) return Set.of();
        var wanted = Set.copyOf(recordIds);
        var latest = new HashSet<UUID>();
        for (var current : decisions.findCurrentOfTeam(workspaceId, teamId))
            if (wanted.contains(current.id())) latest.add(current.id());
        return latest;
    }

    @Override
    public Map<UUID, UUID> decisionVersions(long workspaceId, UUID teamId, Collection<UUID> recordIds) {
        if (recordIds.isEmpty()) return Map.of();
        return decisions.findVersions(workspaceId, teamId, recordIds).stream()
                .collect(Collectors.toMap(DecisionVersion::decisionId, DecisionVersion::versionId));
    }

    private boolean isInWorkspace(long workspaceId, long accountId) {
        return workspaceMembers.activeRole(workspaceId, accountId).isPresent();
    }
}
