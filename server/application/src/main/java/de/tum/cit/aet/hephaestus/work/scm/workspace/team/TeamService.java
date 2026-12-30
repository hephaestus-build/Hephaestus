package de.tum.cit.aet.hephaestus.work.scm.workspace.team;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationMembershipRepository;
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
import java.util.Objects;
import java.util.Set;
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

        return teams.stream()
                .map(team -> TeamInfoDTO.fromTeamWithScopeSettings(
                        team,
                        hiddenTeamIds.contains(team.getId()),
                        new TeamInfoDTO.Scope(listedRepoIds, hiddenMemberIds),
                        page))
                .toList();
    }

    @Transactional
    public boolean updateTeamVisibility(long workspaceId, Long teamId, Boolean hidden) {
        requireTeamWorkspace(workspaceId);
        return workspaceTeamSettingsService
                .updateTeamVisibility(workspaceId, teamId, Boolean.TRUE.equals(hidden))
                .isPresent();
    }

    @Transactional(readOnly = true)
    public boolean isTeamHidden(long workspaceId, Long teamId) {
        return workspaceTeamSettingsService.isTeamHidden(workspaceId, teamId);
    }
}
