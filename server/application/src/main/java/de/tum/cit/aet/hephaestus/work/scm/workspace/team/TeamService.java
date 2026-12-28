package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.permission.TeamRepositoryPermission;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceOrganizationLookup;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamService {

    private final TeamRepository teamRepository;
    private final SyncedWorkspaces workspaces;
    private final WorkspaceOrganizationLookup organizations;
    private final WorkspaceMirror mirror;
    private final WorkspaceTeamSettingsService workspaceTeamSettingsService;
    private final ScmMemberRepository workspaceMembershipService;
    private final RepositoryRepository repositoryRepository;
    private final WorkspaceAccessService access;
    private final RepositoryReadAccess repositoryReadAccess;
    private final WorkspaceMemberships memberships;

    public TeamService(
            TeamRepository teamRepository,
            SyncedWorkspaces workspaces,
            WorkspaceOrganizationLookup organizations,
            WorkspaceMirror mirror,
            WorkspaceTeamSettingsService workspaceTeamSettingsService,
            ScmMemberRepository workspaceMembershipService,
            RepositoryRepository repositoryRepository,
            WorkspaceAccessService access,
            RepositoryReadAccess repositoryReadAccess,
            WorkspaceMemberships memberships) {
        this.teamRepository = teamRepository;
        this.workspaces = workspaces;
        this.organizations = organizations;
        this.mirror = mirror;
        this.workspaceTeamSettingsService = workspaceTeamSettingsService;
        this.workspaceMembershipService = workspaceMembershipService;
        this.repositoryRepository = repositoryRepository;
        this.access = access;
        this.repositoryReadAccess = repositoryReadAccess;
        this.memberships = memberships;
    }

    private SyncedWorkspace requireTeamWorkspace(long workspaceId) {
        return workspaces
                .findTeam(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TeamInfoDTO> getAllTeams(long workspaceId) {
        var workspace = requireTeamWorkspace(workspaceId);
        Organization organization =
                organizations.find(workspace.organizationId()).orElse(null);
        if (organization == null) {
            return List.of();
        }
        long organizationId = Objects.requireNonNull(organization.getId());
        long providerId = organization.getProviderId();

        boolean admin = access.isAdmin();
        Set<Long> hiddenTeamIds = admin ? workspaceTeamSettingsService.getHiddenTeamIds(workspaceId) : Set.of();
        Set<Long> excluded =
                admin ? Set.of() : workspaceTeamSettingsService.getExcludedTeamIds(workspaceId, organizationId, true);
        var hiddenReposByTeam = workspaceTeamSettingsService.getHiddenRepositoriesByTeam(workspaceId);
        Set<Long> hiddenMemberIds = workspaceMembershipService.findHiddenUserIdsByWorkspaceId(workspaceId);
        Set<Long> monitoredRepoIds = listedRepositoryIds(workspaceId);

        List<Team> teams =
                teamRepository.findWithRepoPermissionsByOrganizationIdAndProviderId(organizationId, providerId).stream()
                        .filter(team -> !excluded.contains(team.getId()))
                        .toList();
        // Fills the memberships of the teams above in this transaction; without it each team loads them on its own.
        teamRepository.findWithMembershipsByOrganizationIdAndProviderId(organizationId, providerId);

        Set<Long> teamIds = teams.stream().map(Team::getId).collect(Collectors.toSet());
        Map<Long, Set<Label>> labelFiltersByTeam =
                workspaceTeamSettingsService.getTeamLabelFiltersForTeams(workspaceId, teamIds, monitoredRepoIds);

        return teams.stream()
                .map(team -> convertToDTO(
                        team,
                        hiddenTeamIds,
                        hiddenReposByTeam.getOrDefault(team.getId(), Set.of()),
                        monitoredRepoIds,
                        labelFiltersByTeam,
                        hiddenMemberIds))
                .toList();
    }

    private Set<Long> listedRepositoryIds(long workspaceId) {
        var monitored = repositoryRepository.findMonitoredRepositoryIds(workspaceId);
        return access.isAdmin()
                ? monitored
                : repositoryReadAccess.confirmedForAll(
                        workspaceId, monitored, () -> memberships.currentAccountIds(workspaceId));
    }

    /** One team as the list shows it, with the same reader and repository rules. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<TeamInfoDTO> teamInfo(long workspaceId, Long teamId) {
        var workspace = requireTeamWorkspace(workspaceId);
        Long organization = workspace.organizationId();
        if (organization == null) return Optional.empty();
        boolean admin = access.isAdmin();
        Set<Long> excluded = workspaceTeamSettingsService.getExcludedTeamIds(workspaceId, organization, !admin);
        if (!admin && excluded.contains(teamId)) return Optional.empty();
        var repositories = listedRepositoryIds(workspaceId);
        return mirror.team(workspaceId, teamId).map(team -> {
            var scope = teamRepository.findWithRepoPermissionsByOrganizationIdAndProviderId(
                    organization, team.getProviderId());
            teamRepository.findWithMembershipsById(teamId);
            var permissions = new LinkedHashMap<Long, TeamRepositoryPermission>();
            var pending = new ArrayDeque<Team>();
            var visited = new HashSet<Long>();
            pending.add(team);
            while (!pending.isEmpty()) {
                Team current = pending.remove();
                if (!visited.add(current.getId())) continue;
                current.getRepoPermissions()
                        .forEach(permission -> permissions.putIfAbsent(
                                permission.getRepository().getId(), permission));
                scope.stream()
                        .filter(child -> Objects.equals(current.getId(), child.getParentId()))
                        .filter(child -> !excluded.contains(child.getId()))
                        .forEach(pending::add);
            }
            return TeamInfoDTO.fromTeamWithScopeSettings(
                    team,
                    workspaceTeamSettingsService.isTeamHidden(workspaceId, teamId),
                    workspaceTeamSettingsService
                            .getTeamLabelFiltersForTeams(workspaceId, Set.of(teamId), repositories)
                            .getOrDefault(teamId, Set.of()),
                    workspaceTeamSettingsService
                            .getHiddenRepositoriesByTeam(workspaceId)
                            .getOrDefault(teamId, Set.of()),
                    repositories,
                    workspaceMembershipService.findHiddenUserIdsByWorkspaceId(workspaceId),
                    List.copyOf(permissions.values()));
        });
    }

    @Transactional
    public boolean updateTeamVisibility(long workspaceId, Long teamId, Boolean hidden) {
        requireTeamWorkspace(workspaceId);
        return workspaceTeamSettingsService
                .updateTeamVisibility(workspaceId, teamId, Boolean.TRUE.equals(hidden))
                .isPresent();
    }

    @Transactional
    public boolean updateRepositoryVisibility(
            long workspaceId, Long teamId, Long repositoryId, Boolean hiddenFromContributions) {
        requireTeamWorkspace(workspaceId);
        if (hiddenFromContributions == null) {
            throw new IllegalArgumentException("hiddenFromContributions must not be null");
        }

        return workspaceTeamSettingsService
                .updateRepositoryVisibility(
                        workspaceId, teamId, repositoryId, Boolean.TRUE.equals(hiddenFromContributions))
                .isPresent();
    }

    private TeamInfoDTO convertToDTO(
            Team team,
            Set<Long> hiddenTeamIds,
            Set<Long> hiddenRepoIds,
            Set<Long> monitoredRepoIds,
            Map<Long, Set<Label>> labelFiltersByTeam,
            Set<Long> hiddenMemberIds) {
        boolean isHidden = hiddenTeamIds.contains(team.getId());
        Set<Label> workspaceLabels = labelFiltersByTeam.getOrDefault(team.getId(), Set.of());

        return TeamInfoDTO.fromTeamWithScopeSettings(
                team, isHidden, workspaceLabels, hiddenRepoIds, monitoredRepoIds, hiddenMemberIds);
    }

    @Transactional(readOnly = true)
    public boolean isTeamHidden(long workspaceId, Long teamId) {
        return workspaceTeamSettingsService.isTeamHidden(workspaceId, teamId);
    }

    @Transactional(readOnly = true)
    public Set<Label> getTeamLabelFilters(long workspaceId, Long teamId) {
        return workspaceTeamSettingsService.getTeamLabelFilters(workspaceId, teamId);
    }
}
