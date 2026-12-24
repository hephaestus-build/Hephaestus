package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLookup;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceTeamSettingsService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTeamSettingsService.class);

    private final WorkspaceTeamSettingsRepository teamSettingsRepository;
    private final WorkspaceTeamRepositorySettingsRepository repositorySettingsRepository;
    private final WorkspaceTeamLabelFilterRepository labelFilterRepository;
    private final WorkspaceLookup workspaceLookup;
    private final RepositoryRepository repositoryRepository;
    private final WorkspaceMirror mirror;
    private final ApplicationEventPublisher eventPublisher;

    public WorkspaceTeamSettingsService(
            WorkspaceTeamSettingsRepository teamSettingsRepository,
            WorkspaceTeamRepositorySettingsRepository repositorySettingsRepository,
            WorkspaceTeamLabelFilterRepository labelFilterRepository,
            WorkspaceLookup workspaceLookup,
            RepositoryRepository repositoryRepository,
            WorkspaceMirror mirror,
            ApplicationEventPublisher eventPublisher) {
        this.teamSettingsRepository = teamSettingsRepository;
        this.repositorySettingsRepository = repositorySettingsRepository;
        this.labelFilterRepository = labelFilterRepository;
        this.workspaceLookup = workspaceLookup;
        this.repositoryRepository = repositoryRepository;
        this.mirror = mirror;
        this.eventPublisher = eventPublisher;
    }

    // Team Visibility (Hidden) Settings

    @Transactional(readOnly = true)
    public boolean isTeamHidden(Long workspaceId, Long teamId) {
        return teamSettingsRepository
                .findByWorkspaceIdAndTeamId(workspaceId, teamId)
                .map(WorkspaceTeamSettings::isHidden)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public Set<Long> getHiddenTeamIds(Long workspaceId) {
        return teamSettingsRepository.findHiddenTeamIdsByWorkspace(workspaceId);
    }

    /** Returns empty when the team does not exist in the workspace. */
    @Transactional
    public Optional<WorkspaceTeamSettings> updateTeamVisibility(Workspace workspace, Long teamId, boolean hidden) {
        Long workspaceId = workspace.getId();
        Optional<Team> teamOpt = mirror.team(workspaceId, teamId);
        if (teamOpt.isEmpty()) {
            log.warn(
                    "Skipped team visibility update: reason=teamNotFoundOrWrongWorkspace,"
                            + " teamId={}, workspaceId={}",
                    teamId,
                    workspaceId);
            return Optional.empty();
        }

        Team team = teamOpt.get();
        WorkspaceTeamSettings settings = teamSettingsRepository
                .findByWorkspaceIdAndTeamId(workspaceId, teamId)
                .orElseGet(() -> new WorkspaceTeamSettings(workspace, team));

        settings.setHidden(hidden);
        WorkspaceTeamSettings saved = teamSettingsRepository.save(settings);

        log.info("Updated team visibility: teamId={}, hidden={}, workspaceId={}", teamId, hidden, workspaceId);

        return Optional.of(saved);
    }

    // Repository Contribution Visibility Settings

    @Transactional(readOnly = true)
    public Set<Long> getHiddenRepositoryIds(Long workspaceId) {
        return repositorySettingsRepository.findHiddenRepositoryIdsByWorkspace(workspaceId);
    }

    /** Returns empty when the team or repository does not exist in the workspace. */
    @Transactional
    public Optional<WorkspaceTeamRepositorySettings> updateRepositoryVisibility(
            Workspace workspace, Long teamId, Long repositoryId, boolean hiddenFromContributions) {
        Long workspaceId = workspace.getId();
        Optional<Team> teamOpt = mirror.team(workspaceId, teamId);
        if (teamOpt.isEmpty()) {
            log.warn(
                    "Skipped repository visibility update: reason=teamNotFoundOrWrongWorkspace,"
                            + " teamId={}, workspaceId={}",
                    teamId,
                    workspaceId);
            return Optional.empty();
        }

        Optional<Repository> repoOpt = mirror.repository(workspaceId, repositoryId);
        if (repoOpt.isEmpty()) {
            log.warn(
                    "Skipped repository visibility update: reason=repositoryNotMonitored, repositoryId={}",
                    repositoryId);
            return Optional.empty();
        }

        Team team = teamOpt.get();
        Repository repository = repoOpt.get();

        WorkspaceTeamRepositorySettings settings = repositorySettingsRepository
                .findByWorkspaceIdAndTeamIdAndRepositoryId(workspaceId, teamId, repositoryId)
                .orElseGet(() -> new WorkspaceTeamRepositorySettings(workspace, team, repository));

        settings.setHiddenFromContributions(hiddenFromContributions);
        WorkspaceTeamRepositorySettings saved = repositorySettingsRepository.save(settings);
        eventPublisher.publishEvent(new AgentContextChangedEvent(workspaceId));

        log.info(
                "Updated repository visibility: repositoryId={}, teamId={},"
                        + " hiddenFromContributions={}, workspaceId={}",
                repositoryId,
                teamId,
                hiddenFromContributions,
                workspaceId);

        return Optional.of(saved);
    }

    // Label Filter Settings

    @Transactional(readOnly = true)
    public Set<Label> getTeamLabelFilters(Long workspaceId, Long teamId) {
        Set<Long> monitored = repositoryRepository.findMonitoredRepositoryIds(workspaceId);
        return labelFilterRepository.findLabelsByWorkspaceAndTeam(workspaceId, teamId).stream()
                .filter(label -> monitored.contains(label.getRepository().getId()))
                .collect(Collectors.toSet());
    }

    @Transactional(readOnly = true)
    public Map<Long, Set<Label>> getTeamLabelFiltersForTeams(Long workspaceId, Set<Long> teamIds) {
        if (teamIds == null || teamIds.isEmpty()) {
            return Map.of();
        }

        List<WorkspaceTeamLabelFilter> filters =
                labelFilterRepository.findByWorkspaceIdAndTeamIds(workspaceId, teamIds);
        Set<Long> monitored = repositoryRepository.findMonitoredRepositoryIds(workspaceId);

        // A filter stored for a repository that the workspace no longer monitors stays out of view.
        return filters.stream()
                .filter(filter ->
                        monitored.contains(filter.getLabel().getRepository().getId()))
                .collect(Collectors.groupingBy(
                        filter -> filter.getTeam().getId(),
                        Collectors.mapping(WorkspaceTeamLabelFilter::getLabel, Collectors.toSet())));
    }

    @Transactional
    public Optional<WorkspaceTeamLabelFilter> addLabelFilter(Workspace workspace, Long teamId, Long labelId) {
        Long workspaceId = workspace.getId();
        Optional<Team> teamOpt = mirror.team(workspaceId, teamId);
        if (teamOpt.isEmpty()) {
            log.warn(
                    "Skipped label filter addition: reason=teamNotFoundOrWrongWorkspace, teamId={},"
                            + " workspaceId={}",
                    teamId,
                    workspaceId);
            return Optional.empty();
        }

        Optional<Label> labelOpt = mirror.label(workspaceId, labelId);
        if (labelOpt.isEmpty()) {
            log.warn("Skipped label filter addition: reason=labelNotInMonitoredRepository, labelId={}", labelId);
            return Optional.empty();
        }

        Team team = teamOpt.get();
        Label label = labelOpt.get();

        WorkspaceTeamLabelFilter.Id filterId = new WorkspaceTeamLabelFilter.Id(workspaceId, teamId, labelId);
        if (labelFilterRepository.existsById(filterId)) {
            log.debug(
                    "Skipped label filter addition: reason=filterAlreadyExists, teamId={},"
                            + " labelId={}, workspaceId={}",
                    teamId,
                    labelId,
                    workspaceId);
            return labelFilterRepository.findById(filterId);
        }

        WorkspaceTeamLabelFilter filter = new WorkspaceTeamLabelFilter(workspace, team, label);
        WorkspaceTeamLabelFilter saved = labelFilterRepository.save(filter);

        log.info("Added label filter: labelId={}, teamId={}, workspaceId={}", labelId, teamId, workspaceId);

        return Optional.of(saved);
    }

    @Transactional
    public boolean removeLabelFilter(Workspace workspace, Long teamId, Long labelId) {
        WorkspaceTeamLabelFilter.Id filterId = new WorkspaceTeamLabelFilter.Id(workspace.getId(), teamId, labelId);

        if (!labelFilterRepository.existsById(filterId)) {
            log.debug(
                    "Skipped label filter removal: reason=filterNotExists, teamId={}, labelId={}," + " workspaceId={}",
                    teamId,
                    labelId,
                    workspace.getId());
            return false;
        }

        labelFilterRepository.deleteByWorkspaceIdAndTeamIdAndLabelId(workspace.getId(), teamId, labelId);

        log.info("Removed label filter: labelId={}, teamId={}, workspaceId={}", labelId, teamId, workspace.getId());

        return true;
    }

    // Utility Methods

    @Transactional(readOnly = true)
    public Workspace requireWorkspace(Long workspaceId) {
        return workspaceLookup
                .find(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));
    }
}
