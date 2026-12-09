package de.tum.cit.aet.hephaestus.integration.submission;

import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.core.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.submission.dto.TeamWorkRetentionDTO;
import de.tum.cit.aet.hephaestus.observability.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A workspace's course end, which ends the time its project teams' submitted work is kept (ADR 0165, policy P4). Each
 * version ends at the keep-until or 365 days after its submission, whichever is earlier, and a stored end only ever
 * moves earlier.
 *
 * <p>A change holds the workspace, reads the team mentoring setting again, and then takes the course end's lock, which
 * every submit takes shared: a submit that read the old course end commits before the change, or reads the new one.
 * The change then locks the versions it shortens in id order, as an erasure and a team or item removal do.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamWorkRetentionService {

    private static final Logger log = LoggerFactory.getLogger(TeamWorkRetentionService.class);

    /** The range of a course end: a date outside it is a typing mistake, and far dates overflow the date arithmetic. */
    private static final LocalDate EARLIEST_COURSE_END = LocalDate.of(2000, 1, 1);

    private static final LocalDate LATEST_COURSE_END = LocalDate.of(2100, 12, 31);

    /** The course end is the workspace's default and ceiling for its team projects' work. */
    private static final String WORKSPACE = "WORKSPACE";

    private final TeamWorkRetentionRepository retention;
    private final TeamWorkRetentionProperties properties;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final ConfigAuditPort audit;
    private final PrivacyJournal journal;
    private final Clock clock;

    @Transactional(readOnly = true)
    public TeamWorkRetentionDTO read(long workspaceId) {
        requireTeamMentoring(workspaceId);
        return describe(workspaceId, retention.findCourseEnd(workspaceId).orElse(null));
    }

    /**
     * Sets the course end and moves every later stored end of the workspace's available versions to the keep-until. A
     * change that would end any of them earlier than planned needs {@code confirmed}: it cannot be undone.
     */
    public TeamWorkRetentionDTO set(long workspaceId, LocalDate courseEndsOn, boolean confirmed) {
        holdForChange(workspaceId);
        if (courseEndsOn.isBefore(EARLIEST_COURSE_END) || courseEndsOn.isAfter(LATEST_COURSE_END)) {
            throw new InvalidInputException(
                    "The course end must be between " + EARLIEST_COURSE_END + " and " + LATEST_COURSE_END + ".");
        }
        @Nullable LocalDate before = retention.findCourseEnd(workspaceId).orElse(null);
        Instant keepUntil = keepUntil(courseEndsOn);
        long shortened = retention.countShortened(workspaceId, keepUntil);
        if (shortened > 0 && !confirmed) {
            long endedNow = keepUntil.isAfter(clock.instant()) ? 0 : shortened;
            throw new TeamWorkRetentionShortensException(shortened, endedNow, keepUntil);
        }
        retention.save(workspaceId, courseEndsOn);
        int moved = retention.shorten(workspaceId, keepUntil);
        if (!courseEndsOn.equals(before)) {
            var after = new TeamWorkRetentionAuditSnapshot(courseEndsOn);
            audit.record(
                    before == null
                            ? ConfigAuditEntry.created(
                                    ConfigAuditEntityType.TEAM_WORK_RETENTION, workspaceId, workspaceId, after)
                            : ConfigAuditEntry.updated(
                                    ConfigAuditEntityType.TEAM_WORK_RETENTION,
                                    workspaceId,
                                    workspaceId,
                                    new TeamWorkRetentionAuditSnapshot(before),
                                    after));
        }
        recordChange(workspaceId, courseEndsOn, keepUntil, moved);
        return describe(workspaceId, courseEndsOn);
    }

    /** Clears the course end. Stored ends stay, because they never move later; later submissions get 365 days again. */
    public void clear(long workspaceId) {
        holdForChange(workspaceId);
        @Nullable LocalDate before = retention.findCourseEnd(workspaceId).orElse(null);
        if (before == null || retention.delete(workspaceId) == 0) {
            // A repeated request answers only once the first one's recovery record is stored.
            journal.confirmPending(
                    PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                    Map.of("workspaceId", workspaceId, "endScope", WORKSPACE, "cleared", true));
            return;
        }
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.TEAM_WORK_RETENTION,
                workspaceId,
                workspaceId,
                new TeamWorkRetentionAuditSnapshot(before)));
        recordChange(workspaceId, null, null, 0);
    }

    /**
     * Records the change for recovery, in this transaction: a restore of an older backup sets the course end again from
     * the fact, and ends the versions no later than its keep-until. The log line after the commit carries the whole fact
     * and its entry ID, so a recovery without the journal bucket can list it. The fact names no person, so the log may
     * carry all of it.
     */
    private void recordChange(
            long workspaceId, @Nullable LocalDate courseEndsOn, @Nullable Instant keepUntil, int versionsShortened) {
        UUID entryId = UUID.randomUUID();
        @Nullable Long endsOnDay = courseEndsOn == null ? null : courseEndsOn.toEpochDay();
        @Nullable
        Long keepUntilDay = keepUntil == null
                ? null
                : LocalDate.ofInstant(keepUntil, ZoneOffset.UTC).toEpochDay();
        journal.record(
                entryId,
                PrivacyJournalKind.TEAM_WORK_END_CHANGED,
                endsOnDay == null || keepUntilDay == null
                        ? Map.of("workspaceId", workspaceId, "endScope", WORKSPACE, "cleared", true)
                        : Map.of(
                                "workspaceId",
                                workspaceId,
                                "endScope",
                                WORKSPACE,
                                "cleared",
                                false,
                                "endsOnDay",
                                endsOnDay,
                                "keepUntilDay",
                                keepUntilDay));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "team_work.retention.changed")
                .addKeyValue("privacy.journal.entry.id", entryId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("team_work.end_scope", WORKSPACE)
                .addKeyValue("team_work.cleared", courseEndsOn == null)
                .addKeyValue("team_work.ends_on_day", endsOnDay)
                .addKeyValue("team_work.keep_until_day", keepUntilDay)
                .addKeyValue("team_work.versions_shortened", versionsShortened)
                .log("Changed the course end"));
    }

    /**
     * The keep-until of the workspace for a submit, held against a change of the course end until the caller's
     * transaction ends. Null while the workspace has no course end. The caller holds the workspace first.
     */
    public @Nullable Instant holdKeepUntilForSubmit(long workspaceId) {
        retention.holdForSubmit(workspaceId);
        return retention.findCourseEnd(workspaceId).map(this::keepUntil).orElse(null);
    }

    public Instant keepUntil(LocalDate courseEndsOn) {
        return keepUntil(courseEndsOn, properties.keepAfterCourseEnd());
    }

    /** The start of the day after the course end plus the keep period, in UTC. */
    public static Instant keepUntil(LocalDate courseEndsOn, Period keepAfterCourseEnd) {
        return courseEndsOn
                .plus(keepAfterCourseEnd)
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant();
    }

    private TeamWorkRetentionDTO describe(long workspaceId, @Nullable LocalDate courseEndsOn) {
        return new TeamWorkRetentionDTO(
                courseEndsOn,
                courseEndsOn == null ? null : keepUntil(courseEndsOn),
                properties.keepAfterCourseEnd().toString(),
                retention.findEarliestExpiry(workspaceId));
    }

    private void holdForChange(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw teamProjectsUnavailable();
        // Read after the lock: the setting can have been turned off while this waited.
        requireTeamMentoring(workspaceId);
        retention.holdForChange(workspaceId);
    }

    private void requireTeamMentoring(long workspaceId) {
        boolean enabled = workspaces
                .findById(workspaceId)
                .map(workspace -> workspace.features().teamMentorEnabled())
                .orElse(false);
        if (!enabled) throw teamProjectsUnavailable();
    }

    private static EntityNotFoundException teamProjectsUnavailable() {
        return new EntityNotFoundException("Team projects are not available in this workspace.");
    }
}
