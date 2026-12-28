package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.accounts.access.CurrentScmIdentityHolder;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import de.tum.cit.aet.hephaestus.workspaces.event.AgentContextChangedEvent;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Arrays;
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
    private final RepositoryRepository repositoryRepository;
    private final WorkspaceMirror mirror;
    private final WorkspaceLocks locks;
    private final AuditLog audit;
    private final ApplicationEventPublisher eventPublisher;

    public WorkspaceTeamSettingsService(
            WorkspaceTeamSettingsRepository teamSettingsRepository,
            WorkspaceTeamRepositorySettingsRepository repositorySettingsRepository,
            WorkspaceTeamLabelFilterRepository labelFilterRepository,
            RepositoryRepository repositoryRepository,
            WorkspaceMirror mirror,
            WorkspaceLocks locks,
            AuditLog audit,
            ApplicationEventPublisher eventPublisher) {
        this.teamSettingsRepository = teamSettingsRepository;
        this.repositorySettingsRepository = repositorySettingsRepository;
        this.labelFilterRepository = labelFilterRepository;
        this.repositoryRepository = repositoryRepository;
        this.mirror = mirror;
        this.locks = locks;
        this.audit = audit;
        this.eventPublisher = eventPublisher;
    }

    // Team Visibility (Hidden) Settings

    @Transactional(readOnly = true)
    public boolean isTeamHidden(Long workspaceId, Long teamId) {
        return teamSettingsRepository
                .findById(new WorkspaceTeamSettings.Id(workspaceId, teamId))
                .map(WorkspaceTeamSettings::isHidden)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public Set<Long> getHiddenTeamIds(Long workspaceId) {
        return teamSettingsRepository.findHiddenTeamIdsByWorkspace(workspaceId);
    }

    /** A descendant can carry its parent's name in its provider path. */
    @Transactional(readOnly = true)
    public Set<Long> getExcludedTeamIds(long workspaceId, long organizationId, boolean excludeSecret) {
        var secretTeamProviders = Arrays.stream(IdentityProviderType.values())
                .filter(IdentityProviderType::keepsSecretTeamsFromMembers)
                .map(Enum::name)
                .toList();
        return teamSettingsRepository.findExcludedTeamIds(
                workspaceId,
                organizationId,
                excludeSecret,
                secretTeamProviders,
                CurrentScmIdentityHolder.getUserId().orElse(null));
    }

    /** Returns empty when the team does not exist in the workspace. */
    @Transactional
    public Optional<WorkspaceTeamSettings> updateTeamVisibility(long workspaceId, Long teamId, boolean hidden) {
        if (locks.lockActive(workspaceId).isEmpty()) return Optional.empty();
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
                .findById(new WorkspaceTeamSettings.Id(workspaceId, teamId))
                .orElseGet(() -> new WorkspaceTeamSettings(workspaceId, team));

        auditVisibility(workspaceId, "team-" + teamId, !settings.isHidden(), !hidden);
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

    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> getHiddenRepositoriesByTeam(long workspaceId) {
        return repositorySettingsRepository.findHiddenRepositories(workspaceId).stream()
                .collect(Collectors.groupingBy(
                        WorkspaceTeamRepositorySettingsRepository.HiddenRepository::getTeamId,
                        Collectors.mapping(
                                WorkspaceTeamRepositorySettingsRepository.HiddenRepository::getRepositoryId,
                                Collectors.toSet())));
    }

    /** Returns empty when the team or repository does not exist in the workspace. */
    @Transactional
    public Optional<WorkspaceTeamRepositorySettings> updateRepositoryVisibility(
            long workspaceId, Long teamId, Long repositoryId, boolean hiddenFromContributions) {
        if (locks.lockActive(workspaceId).isEmpty()) return Optional.empty();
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
                .findById(new WorkspaceTeamRepositorySettings.Id(workspaceId, teamId, repositoryId))
                .orElseGet(() -> new WorkspaceTeamRepositorySettings(workspaceId, team, repository));

        auditVisibility(
                workspaceId,
                "team-" + teamId + "-repository-" + repositoryId,
                !settings.isHiddenFromContributions(),
                !hiddenFromContributions);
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
    public Map<Long, Set<Label>> getTeamLabelFiltersForTeams(
            Long workspaceId, Set<Long> teamIds, Set<Long> repositoryIds) {
        if (teamIds == null || teamIds.isEmpty()) {
            return Map.of();
        }

        List<WorkspaceTeamLabelFilter> filters =
                labelFilterRepository.findByWorkspaceIdAndTeamIds(workspaceId, teamIds);
        return filters.stream()
                .filter(filter ->
                        repositoryIds.contains(filter.getLabel().getRepository().getId()))
                .collect(Collectors.groupingBy(
                        filter -> filter.getTeam().getId(),
                        Collectors.mapping(WorkspaceTeamLabelFilter::getLabel, Collectors.toSet())));
    }

    @Transactional
    public Optional<WorkspaceTeamLabelFilter> addLabelFilter(long workspaceId, Long teamId, Long labelId) {
        if (locks.lockActive(workspaceId).isEmpty()) return Optional.empty();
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
            auditVisibility(workspaceId, "team-" + teamId + "-label-" + labelId, true, true);
            log.debug(
                    "Skipped label filter addition: reason=filterAlreadyExists, teamId={},"
                            + " labelId={}, workspaceId={}",
                    teamId,
                    labelId,
                    workspaceId);
            return labelFilterRepository.findById(filterId);
        }

        WorkspaceTeamLabelFilter filter = new WorkspaceTeamLabelFilter(workspaceId, team, label);
        WorkspaceTeamLabelFilter saved = labelFilterRepository.save(filter);
        auditVisibility(workspaceId, "team-" + teamId + "-label-" + labelId, false, true);

        log.info("Added label filter: labelId={}, teamId={}, workspaceId={}", labelId, teamId, workspaceId);

        return Optional.of(saved);
    }

    @Transactional
    public boolean removeLabelFilter(long workspaceId, Long teamId, Long labelId) {
        WorkspaceTeamLabelFilter.Id filterId = new WorkspaceTeamLabelFilter.Id(workspaceId, teamId, labelId);

        if (locks.lockActive(workspaceId).isEmpty()) return false;
        if (!labelFilterRepository.existsById(filterId)) {
            auditVisibility(workspaceId, "team-" + teamId + "-label-" + labelId, false, false);
            log.debug(
                    "Skipped label filter removal: reason=filterNotExists, teamId={}, labelId={}," + " workspaceId={}",
                    teamId,
                    labelId,
                    workspaceId);
            return false;
        }

        labelFilterRepository.deleteByWorkspaceIdAndTeamIdAndLabelId(workspaceId, teamId, labelId);
        auditVisibility(workspaceId, "team-" + teamId + "-label-" + labelId, true, false);

        log.info("Removed label filter: labelId={}, teamId={}, workspaceId={}", labelId, teamId, workspaceId);

        return true;
    }

    private void auditVisibility(long workspaceId, String subject, boolean previous, boolean next) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.WORKSPACE_VISIBILITY,
                subject,
                workspaceId,
                new ActivityScopeSnapshot(previous),
                new ActivityScopeSnapshot(next)));
    }

    record ActivityScopeSnapshot(boolean included) implements ConfigAuditSnapshot {}
}
