package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRootDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRosterMemberDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmMemberRepository;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceRepositoryListing;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TeamService {

    private final TeamRepository teamRepository;
    private final SyncedWorkspaces workspaces;
    private final WorkspaceMirror mirror;
    private final WorkspaceTeamSettingsService workspaceTeamSettingsService;
    private final ScmMemberRepository workspaceMembershipService;
    private final RepositoryRepository repositoryRepository;
    private final WorkspaceAccessService access;
    private final WorkspaceRepositoryListing repositoryListing;
    private final OrganizationMembershipRepository memberships;

    private void requireTeamWorkspace(long workspaceId) {
        if (workspaces.findTeam(workspaceId).isEmpty()) throw new EntityNotFoundException("Workspace", workspaceId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TeamInfoDTO> getAllTeams(long workspaceId) {
        requireTeamWorkspace(workspaceId);
        return mirror.roots(workspaceId).stream()
                .flatMap(root -> teams(workspaceId, root.organization(), root.page()).stream())
                .toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TeamRootDTO> getRoots(long workspaceId) {
        requireTeamWorkspace(workspaceId);
        var hidden = workspaceMembershipService.findHiddenUserIdsByWorkspaceId(workspaceId);
        return mirror.roots(workspaceId).stream()
                .filter(root -> {
                    var org = root.organization();
                    return !Objects.requireNonNull(root.page().sources().get(org.getProviderId()))
                                    .manifest()
                                    .rootIsTeam()
                            || !teamRepository.isHiddenRoot(
                                    workspaceId, org.getId(), org.getProviderId(), org.getNativeId());
                })
                .map(root -> root(root.organization(), hidden, root.page()))
                .toList();
    }

    private TeamRootDTO root(Organization org, Set<Long> hidden, ScmReferences.Page page) {
        var source = Objects.requireNonNull(page.sources().get(org.getProviderId()));
        var path = org.getLogin();
        var root = source.manifest().rootPage(path);
        var webUrl = source.pageUrl(path);
        var reference = new ProviderReference.Visible(
                "AVAILABLE",
                org.getNativeId().toString(),
                root.referenceKind(),
                source.origin(),
                new ProviderReference.Noun(root.noun().one(), root.noun().many()),
                null,
                org.getName(),
                path,
                webUrl,
                null,
                null,
                null,
                null);
        var roster = memberships.roster(org.getId(), org.getProviderId()).stream()
                .filter(member -> !hidden.contains(member.id()))
                .map(member -> new TeamRosterMemberDTO(
                        new UserInfoDTO(
                                member.id(),
                                member.login(),
                                page.person(
                                        org.getProviderId(),
                                        member.id(),
                                        member.login(),
                                        member.name(),
                                        member.avatarUrl(),
                                        member.htmlUrl())),
                        member.nativeId(),
                        member.nativeRole(),
                        member.origin()))
                .toList();
        return new TeamRootDTO(
                org.getId(),
                reference,
                root.kind(),
                path,
                Objects.requireNonNull(source.origin().host()),
                org.getProviderId(),
                source.connectionId(),
                org.getNativeId(),
                org.getLastSyncAt(),
                webUrl,
                source.pageUrl(root.members()),
                roster);
    }

    private List<TeamInfoDTO> teams(long workspaceId, Organization organization, ScmReferences.Page page) {
        long organizationId = Objects.requireNonNull(organization.getId());
        long providerId = organization.getProviderId();

        boolean admin = access.isAdmin();
        Set<Long> hiddenTeamIds = admin ? workspaceTeamSettingsService.getHiddenTeamIds(workspaceId) : Set.of();
        Set<Long> excluded =
                admin ? Set.of() : workspaceTeamSettingsService.getExcludedTeamIds(workspaceId, organizationId, true);
        Set<Long> hiddenMemberIds = workspaceMembershipService.findHiddenUserIdsByWorkspaceId(workspaceId);
        Set<Long> listedRepoIds = repositoryListing.repositoryIds(workspaceId);

        List<Team> teams =
                teamRepository.findWithRepoPermissionsByOrganizationIdAndProviderId(organizationId, providerId).stream()
                        .filter(team -> !excluded.contains(team.getId()))
                        .toList();
        // Fills the memberships of the teams above in this transaction; without it each team loads them on its own.
        teamRepository.findWithMembershipsByOrganizationIdAndProviderId(organizationId, providerId);
        if (Objects.requireNonNull(page.sources().get(providerId)).manifest().rootIsTeam()) {
            teamRepository.findWithInheritedMembersByOrganizationIdAndProviderId(organizationId, providerId);
        }

        Set<Long> teamIds = teams.stream().map(Team::getId).collect(Collectors.toSet());
        Map<Long, Set<Long>> hiddenRepositoryIdsByTeam =
                workspaceTeamSettingsService.getHiddenRepositoryIdsByTeam(workspaceId, teamIds);
        Map<Long, Set<Label>> labelFiltersByTeam =
                workspaceTeamSettingsService.getTeamLabelFiltersForTeams(workspaceId, teamIds, listedRepoIds);

        return teams.stream()
                .map(team -> convertToDTO(
                        team,
                        hiddenTeamIds,
                        hiddenRepositoryIdsByTeam.getOrDefault(team.getId(), Set.of()),
                        listedRepoIds,
                        labelFiltersByTeam,
                        hiddenMemberIds,
                        page))
                .toList();
    }

    /** One team of the workspace as the team list shows it, or empty when the team is not in the workspace. */
    @Transactional(readOnly = true)
    public Optional<TeamInfoDTO> teamInfo(long workspaceId, Long teamId) {
        return mirror.team(workspaceId, teamId)
                .flatMap(team -> mirror.roots(workspaceId).stream()
                        .filter(root -> root.contains(team))
                        .findFirst()
                        .map(root -> {
                            // Fill the team's permissions and memberships in this transaction, each in its own query.
                            teamRepository.findWithRepoPermissionsById(teamId);
                            teamRepository.findWithMembershipsById(teamId);
                            return convertToDTO(
                                    team,
                                    workspaceTeamSettingsService.getHiddenTeamIds(workspaceId),
                                    workspaceTeamSettingsService
                                            .getHiddenRepositoryIdsByTeam(workspaceId, Set.of(teamId))
                                            .getOrDefault(teamId, Set.of()),
                                    repositoryRepository.findMonitoredRepositoryIds(workspaceId),
                                    Map.of(
                                            teamId,
                                            workspaceTeamSettingsService.getTeamLabelFilters(workspaceId, teamId)),
                                    workspaceMembershipService.findHiddenUserIdsByWorkspaceId(workspaceId),
                                    root.page());
                        }));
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
            Set<Long> hiddenMemberIds,
            ScmReferences.Page page) {
        boolean isHidden = hiddenTeamIds.contains(team.getId());
        Set<Label> workspaceLabels = labelFiltersByTeam.getOrDefault(team.getId(), Set.of());

        return TeamInfoDTO.fromTeamWithScopeSettings(
                team,
                isHidden,
                workspaceLabels,
                new TeamInfoDTO.Scope(hiddenRepoIds, monitoredRepoIds, hiddenMemberIds),
                page);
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
