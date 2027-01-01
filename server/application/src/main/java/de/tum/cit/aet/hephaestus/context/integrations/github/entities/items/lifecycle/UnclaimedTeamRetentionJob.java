package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.lifecycle;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceSyncStates;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.Team;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes a team that is without an organization for {@link #RETENTION}. A sync gives each team it lists its
 * organization, so nobody who syncs has such a team. No erasure of a workspace can find one that holds nothing of that
 * workspace, and its members must not stay behind.
 *
 * <p>A team stays longer while a workspace that has settings for it has not finished a team sync since: its own sync
 * could still claim the team. The settings do not prove whose team it is.
 */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
@RequiredArgsConstructor
@WorkspaceAgnostic("A team without an organization belongs to no workspace")
public class UnclaimedTeamRetentionJob {

    static final Duration RETENTION = Duration.ofDays(30);
    private static final Logger log = LoggerFactory.getLogger(UnclaimedTeamRetentionJob.class);

    private final TeamRepository teams;
    private final WorkspaceSyncStates states;
    private final Clock clock;

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "P1D", initialDelayString = "PT6H")
    @SchedulerLock(name = "unclaimed-team-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @Transactional
    public void deleteUnclaimed() {
        List<Team> expired =
                teams.findAllByOrganizationMissingSinceBefore(clock.instant().minus(RETENTION));
        List<Team> unclaimed = expired.stream()
                .filter(team -> !awaitsATeamSync(team, teams, states))
                .toList();
        if (expired.isEmpty()) return;
        teams.deleteAll(unclaimed);
        log.info(
                "Deleted teams without an organization: count={}, keptForSettings={}",
                unclaimed.size(),
                expired.size() - unclaimed.size());
    }

    /** Whether a workspace that has settings for the team has not finished a team sync since the organization is missing. */
    static boolean awaitsATeamSync(Team team, TeamRepository teams, WorkspaceSyncStates states) {
        Instant since = Objects.requireNonNull(team.getOrganizationMissingSince());
        return states.anyAwaitsTeamSync(teams.findWorkspaceIdsWithSettings(team.getId()), team.getServerId(), since);
    }
}
