package de.tum.cit.aet.hephaestus.work.scm.workspace;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamInfoDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserTeamsDTO;
import de.tum.cit.aet.hephaestus.work.scm.workspace.settings.WorkspaceTeamSettingsService;
import de.tum.cit.aet.hephaestus.work.scm.workspace.team.TeamService;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.SyncedWorkspaces.SyncedWorkspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Gatherers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic(
        "Manages team labels across workspaces - operates on workspace context, not within" + " workspace scope")
public class WorkspaceTeamLabelService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTeamLabelService.class);

    private final WorkspaceLookup workspaceLookup;
    private final WorkspaceMirror mirror;
    private final ScmMemberRepository workspaceMembershipRepository;
    private final WorkspaceTeamSettingsService workspaceTeamSettingsService;
    private final WorkspaceTeamScopeResolver workspaceTeamScopeResolver;
    private final TeamService teamService;
    private final WorkspaceAccessService access;

    public WorkspaceTeamLabelService(
            WorkspaceLookup workspaceLookup,
            WorkspaceMirror mirror,
            ScmMemberRepository workspaceMembershipRepository,
            WorkspaceTeamSettingsService workspaceTeamSettingsService,
            WorkspaceTeamScopeResolver workspaceTeamScopeResolver,
            TeamService teamService,
            WorkspaceAccessService access) {
        this.workspaceLookup = workspaceLookup;
        this.mirror = mirror;
        this.workspaceMembershipRepository = workspaceMembershipRepository;
        this.workspaceTeamSettingsService = workspaceTeamSettingsService;
        this.workspaceTeamScopeResolver = workspaceTeamScopeResolver;
        this.teamService = teamService;
        this.access = access;
    }

    private Predicate<Team> inScope(SyncedWorkspace workspace) {
        WorkspaceTeamScope scope =
                workspaceTeamScopeResolver.resolve(workspace.organizationId()).orElse(null);
        return scope == null ? team -> false : scope::contains;
    }

    // User/Team Queries

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<UserTeamsDTO> getUsersWithTeams(WorkspaceContext workspaceContext) {
        SyncedWorkspace workspace = requireWorkspace(requireSlug(workspaceContext));
        log.debug("Retrieved users with teams: workspaceId={}", workspace.id());
        var current = workspaceMembershipRepository.currentMembers(workspace.id(), null, null);
        if (current.isEmpty()) return List.of();
        // Stay below the PostgreSQL parameter limit even when Hibernate pads an IN list.
        List<User> users = current.stream()
                .map(ScmMemberRepository.Member::getUserId)
                .gather(Gatherers.windowFixed(32_768))
                .flatMap(ids -> workspaceMembershipRepository.withTeams(ids).stream())
                .toList();
        boolean admin = access.isAdmin();
        Set<Long> hiddenTeamIds = admin ? workspaceTeamSettingsService.getHiddenTeamIds(workspace.id()) : Set.of();
        Long organizationId = workspace.organizationId();
        Set<Long> excluded = admin || organizationId == null
                ? Set.of()
                : workspaceTeamSettingsService.getExcludedTeamIds(workspace.id(), organizationId, true);
        Set<Long> hiddenMemberIds = current.stream()
                .filter(ScmMemberRepository.Member::getHidden)
                .map(ScmMemberRepository.Member::getUserId)
                .collect(Collectors.toSet());
        // User memberships span tenants; filter teams to this workspace independently of the roster.
        Predicate<Team> inScope = inScope(workspace).and(team -> !excluded.contains(team.getId()));
        return users.stream()
                .map(user -> UserTeamsDTO.fromUserWithScopeSettings(
                        user, hiddenTeamIds, hiddenMemberIds.contains(user.getId()), inScope))
                .toList();
    }

    // Label Management

    public Optional<TeamInfoDTO> addLabelToTeam(String slug, Long teamId, Long labelId) {
        SyncedWorkspace workspace = requireWorkspace(slug);
        if (workspaceTeamSettingsService
                .addLabelFilter(workspace.id(), teamId, labelId)
                .isEmpty()) {
            return Optional.empty();
        }
        return teamService.teamInfo(workspace.id(), teamId);
    }

    public Optional<TeamInfoDTO> addLabelToTeam(WorkspaceContext workspaceContext, Long teamId, Long labelId) {
        return addLabelToTeam(requireSlug(workspaceContext), teamId, labelId);
    }

    public Optional<TeamInfoDTO> removeLabelFromTeam(String slug, Long teamId, Long labelId) {
        long workspaceId = requireWorkspace(slug).id();
        log.debug("Removing label from team: labelId={}, teamId={}, workspaceId={}", labelId, teamId, workspaceId);

        if (mirror.team(workspaceId, teamId).isEmpty()) {
            return Optional.empty();
        }
        workspaceTeamSettingsService.removeLabelFilter(workspaceId, teamId, labelId);
        return teamService.teamInfo(workspaceId, teamId);
    }

    public Optional<TeamInfoDTO> removeLabelFromTeam(WorkspaceContext workspaceContext, Long teamId, Long labelId) {
        return removeLabelFromTeam(requireSlug(workspaceContext), teamId, labelId);
    }

    // Helper Methods

    private SyncedWorkspace requireWorkspace(String slug) {
        if (isBlank(slug)) {
            throw new IllegalArgumentException("Workspace slug must not be blank.");
        }
        return workspaceLookup.findBySlug(slug).orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
    }

    private String requireSlug(WorkspaceContext workspaceContext) {
        Objects.requireNonNull(workspaceContext, "WorkspaceContext must not be null");
        String slug = workspaceContext.slug();
        if (isBlank(slug)) {
            throw new IllegalArgumentException("Workspace context slug must not be blank.");
        }
        return slug;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
