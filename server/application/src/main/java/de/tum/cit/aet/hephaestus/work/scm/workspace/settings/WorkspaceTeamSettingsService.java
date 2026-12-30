package de.tum.cit.aet.hephaestus.work.scm.workspace.settings;

import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.workspace.WorkspaceMirror;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkspaceTeamSettingsService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceTeamSettingsService.class);

    private final WorkspaceTeamSettingsRepository teamSettingsRepository;
    private final WorkspaceMirror mirror;

    public WorkspaceTeamSettingsService(
            WorkspaceTeamSettingsRepository teamSettingsRepository, WorkspaceMirror mirror) {
        this.teamSettingsRepository = teamSettingsRepository;
        this.mirror = mirror;
    }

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
        return excludedTeamIds(workspaceId, organizationId, true, excludeSecret);
    }

    /** The secret teams that the tool does not show to the reader, with the teams inside them that they are not in. */
    @Transactional(readOnly = true)
    public Set<Long> getSecretTeamIds(long workspaceId, long organizationId) {
        return excludedTeamIds(workspaceId, organizationId, false, true);
    }

    private Set<Long> excludedTeamIds(
            long workspaceId, long organizationId, boolean excludeHidden, boolean excludeSecret) {
        var secretTeamProviders = Arrays.stream(IdentityProviderType.values())
                .filter(IdentityProviderType::keepsSecretTeamsFromMembers)
                .map(Enum::name)
                .toList();
        return teamSettingsRepository.findExcludedTeamIds(
                workspaceId,
                organizationId,
                excludeHidden,
                excludeSecret,
                secretTeamProviders,
                CurrentAccount.idOrNull());
    }

    /** Returns empty when the team does not exist in the workspace. */
    @Transactional
    public Optional<WorkspaceTeamSettings> updateTeamVisibility(long workspaceId, Long teamId, boolean hidden) {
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

        settings.setHidden(hidden);
        WorkspaceTeamSettings saved = teamSettingsRepository.save(settings);

        log.info("Updated team visibility: teamId={}, hidden={}, workspaceId={}", teamId, hidden, workspaceId);

        return Optional.of(saved);
    }
}
