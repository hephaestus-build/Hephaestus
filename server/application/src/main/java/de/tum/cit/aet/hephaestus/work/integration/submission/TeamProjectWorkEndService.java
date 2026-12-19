package de.tum.cit.aet.hephaestus.work.integration.submission;

import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamProjectWorkEndDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The end of one team project's work, inside the workspace's end, which stays the ceiling and the default (ADR 0165,
 * policy P4). A version of the project ends at the earlier of the two keep-untils, or 365 days after its submission if
 * that is earlier. A stored end only ever moves earlier, and a change touches no sibling project's versions.
 *
 * <p>A change locks the workspace, then the team {@code FOR SHARE}, then the workspace's lock of its ends, as {@link
 * TeamWorkRetentionService} describes. So it waits for a removal of the team and for every change of an end of the
 * workspace, and its versions are locked in id order.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamProjectWorkEndService {

    private final TeamProjectWorkEndRepository ends;
    private final TeamWorkRetentionService retention;
    private final ProjectTeams teams;
    private final ConfigAuditPort audit;
    private final Clock clock;

    @Transactional(readOnly = true)
    public TeamProjectWorkEndDTO read(long workspaceId, UUID teamId) {
        retention.requireTeamMentoring(workspaceId);
        if (!teams.isStandingTeam(workspaceId, teamId)) throw teamProjectNotFound(teamId);
        return describe(workspaceId, teamId, ends.findEnd(workspaceId, teamId).orElse(null));
    }

    /**
     * Sets the project's end and moves every later stored end of its available versions to the keep-until. A change
     * that would end any of them earlier than planned needs {@code confirmed}: it cannot be undone.
     */
    public TeamProjectWorkEndDTO set(long workspaceId, UUID teamId, LocalDate endsOn, boolean confirmed) {
        holdForChange(workspaceId, teamId);
        retention.requireSupportedEnd(endsOn);
        @Nullable LocalDate before = ends.findEnd(workspaceId, teamId).orElse(null);
        Instant keepUntil = retention.keepUntil(endsOn);
        long shortened = ends.countShortened(workspaceId, teamId, keepUntil);
        if (shortened > 0 && !confirmed) {
            long endedNow = keepUntil.isAfter(clock.instant()) ? 0 : shortened;
            throw new TeamWorkRetentionShortensException(shortened, endedNow, keepUntil);
        }
        ends.save(workspaceId, teamId, endsOn);
        int moved = ends.shorten(workspaceId, teamId, keepUntil);
        if (!endsOn.equals(before)) {
            var after = new TeamProjectWorkEndAuditSnapshot(endsOn);
            audit.record(
                    before == null
                            ? ConfigAuditEntry.created(
                                    ConfigAuditEntityType.TEAM_PROJECT_WORK_END, teamId, workspaceId, after)
                            : ConfigAuditEntry.updated(
                                    ConfigAuditEntityType.TEAM_PROJECT_WORK_END,
                                    teamId,
                                    workspaceId,
                                    new TeamProjectWorkEndAuditSnapshot(before),
                                    after));
        }
        // The project's own keep-until: a restore caps the project with it, and the workspace's facts cap it as well.
        retention.recordChange(workspaceId, teamId, endsOn, keepUntil, moved);
        return describe(workspaceId, teamId, endsOn);
    }

    /** Clears the project's end. Stored ends stay; later submissions end at the workspace's end again. */
    public void clear(long workspaceId, UUID teamId) {
        holdForChange(workspaceId, teamId);
        @Nullable LocalDate before = ends.findEnd(workspaceId, teamId).orElse(null);
        if (before == null || ends.delete(workspaceId, teamId) == 0) {
            retention.confirmPendingClear(workspaceId, teamId);
            return;
        }
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.TEAM_PROJECT_WORK_END,
                teamId,
                workspaceId,
                new TeamProjectWorkEndAuditSnapshot(before)));
        retention.recordChange(workspaceId, teamId, null, null, 0);
    }

    private TeamProjectWorkEndDTO describe(long workspaceId, UUID teamId, @Nullable LocalDate endsOn) {
        return new TeamProjectWorkEndDTO(
                endsOn,
                TeamWorkRetentionService.earlier(
                        endsOn == null ? null : retention.keepUntil(endsOn), retention.findKeepUntil(workspaceId)),
                retention.keepAfterEnd(),
                ends.findEarliestExpiry(workspaceId, teamId));
    }

    /** The workspace, then the team, then the lock of the workspace's ends: a removed team stays removed meanwhile. */
    private void holdForChange(long workspaceId, UUID teamId) {
        retention.holdWorkspaceForChange(workspaceId);
        if (teams.hold(workspaceId, teamId)
                .filter(ProjectTeams.Hold.STANDING::equals)
                .isEmpty()) throw teamProjectNotFound(teamId);
        retention.holdEndsForChange(workspaceId);
    }

    /** The same answer as for a project that does not exist: another workspace's project or a removed one. */
    private static EntityNotFoundException teamProjectNotFound(UUID teamId) {
        return new EntityNotFoundException("team project", teamId.toString());
    }
}
