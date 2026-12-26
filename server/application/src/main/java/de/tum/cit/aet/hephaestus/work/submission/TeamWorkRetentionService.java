package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkRetentionDTO;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamWorkShorteningDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A workspace's default project end, which ends the time its project teams' submitted work is kept (ADR 0165, policy
 * P4). Each version ends at the keep-until or 365 days after its submission, whichever is earlier, and a stored end
 * only ever moves earlier.
 *
 * <p>The default project end is the default and the ceiling of each team project's own work end ({@link
 * TeamProjectWorkEndService}): a version ends at the earlier of the two keep-untils.
 *
 * <p>A change of either end locks, in this order: the workspace, then (for a team project's end) the team {@code FOR
 * SHARE}, then the workspace's lock of its ends, which every submit takes shared after the team. A submit that read an
 * old end commits before the change, or reads the new one, and the journal records the changes in their commit order.
 * The change then locks the versions it shortens in id order, as an erasure and a team or item removal do.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional
public class TeamWorkRetentionService {

    private static final Logger log = LoggerFactory.getLogger(TeamWorkRetentionService.class);

    /**
     * The range of a default project end: a date outside it is a typing mistake, and far dates overflow the date
     * arithmetic.
     */
    private static final LocalDate EARLIEST_PROJECT_END = LocalDate.of(2000, 1, 1);

    private static final LocalDate LATEST_PROJECT_END = LocalDate.of(2100, 12, 31);

    /** What a work end covers: the workspace's default and ceiling, or one team project's work inside it. */
    private static final String WORKSPACE = "WORKSPACE";

    private static final String TEAM_PROJECT = "TEAM_PROJECT";

    private final TeamWorkRetentionRepository retention;
    private final TeamProjectWorkEndRepository projectEnds;
    private final TeamWorkRetentionProperties properties;
    private final WorkspaceLocks workspaceLocks;
    private final WorkspaceQueries workspaces;
    private final AuditLog audit;
    private final PrivacyJournal journal;
    private final Clock clock;

    @Transactional(readOnly = true)
    public TeamWorkRetentionDTO read(long workspaceId) {
        requireTeamMentoring(workspaceId);
        return describe(
                workspaceId, retention.findDefaultProjectEnd(workspaceId).orElse(null));
    }

    /**
     * Sets the default project end and moves every later stored end of the workspace's available versions to the
     * keep-until. A change that would end any of them earlier than planned needs {@code confirmed} with the current values:
     * it cannot be undone.
     */
    public TeamWorkRetentionDTO set(
            long workspaceId, LocalDate defaultProjectEndsOn, @Nullable TeamWorkShorteningDTO confirmed) {
        holdForChange(workspaceId);
        requireSupportedEnd(defaultProjectEndsOn);
        @Nullable
        LocalDate before = retention.findDefaultProjectEnd(workspaceId).orElse(null);
        Instant keepUntil = keepUntil(defaultProjectEndsOn);
        requireConfirmed(retention.countShortened(workspaceId, keepUntil), keepUntil, confirmed);
        retention.save(workspaceId, defaultProjectEndsOn);
        int moved = retention.shorten(workspaceId, keepUntil);
        if (!defaultProjectEndsOn.equals(before)) {
            var after = new TeamWorkRetentionAuditSnapshot(defaultProjectEndsOn);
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
        recordChange(workspaceId, null, defaultProjectEndsOn, keepUntil, moved);
        return describe(workspaceId, defaultProjectEndsOn);
    }

    /**
     * Clears the default project end. Stored ends stay, because they never move later; later submissions end at their team
     * project's own end, or 365 days after they are submitted.
     */
    public void clear(long workspaceId) {
        holdForChange(workspaceId);
        @Nullable
        LocalDate before = retention.findDefaultProjectEnd(workspaceId).orElse(null);
        if (before == null || retention.delete(workspaceId) == 0) {
            confirmPendingClear(workspaceId, null);
            return;
        }
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.TEAM_WORK_RETENTION,
                workspaceId,
                workspaceId,
                new TeamWorkRetentionAuditSnapshot(before)));
        recordChange(workspaceId, null, null, null, 0);
    }

    /** A repeated clear answers only once the first one's recovery record is stored. */
    public void confirmPendingClear(long workspaceId, @Nullable UUID teamId) {
        journal.confirmPending(PrivacyJournalKind.TEAM_WORK_END_CHANGED, scope(workspaceId, teamId, true));
    }

    /**
     * Records the change of the workspace's end, or of the team project's end when {@code teamId} is set, for
     * recovery, in this transaction: a restore of an older backup sets the end again from the fact, and ends that
     * scope's versions no later than its keep-until. The log line after the commit carries the whole fact and its entry
     * ID, so a recovery without the journal bucket can list it. The fact names no person, so the log may carry all of
     * it. It takes the lock of the workspace's ends, which the caller holds already, so no fact is recorded outside it
     * and the journal records the changes in their commit order.
     */
    public void recordChange(
            long workspaceId,
            @Nullable UUID teamId,
            @Nullable LocalDate endsOn,
            @Nullable Instant keepUntil,
            int versionsShortened) {
        // A second take in the same transaction returns at once.
        holdEndsForChange(workspaceId);
        UUID entryId = UUID.randomUUID();
        @Nullable Long endsOnDay = endsOn == null ? null : endsOn.toEpochDay();
        @Nullable
        Long keepUntilDay = keepUntil == null
                ? null
                : LocalDate.ofInstant(keepUntil, ZoneOffset.UTC).toEpochDay();
        Map<String, Object> refs = scope(workspaceId, teamId, endsOnDay == null || keepUntilDay == null);
        if (endsOnDay != null && keepUntilDay != null) {
            refs.put("endsOnDay", endsOnDay);
            refs.put("keepUntilDay", keepUntilDay);
        }
        journal.record(entryId, PrivacyJournalKind.TEAM_WORK_END_CHANGED, Map.copyOf(refs));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "team_work.retention.changed")
                .addKeyValue("privacy.journal.entry.id", entryId)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .addKeyValue("team_work.end_scope", teamId == null ? WORKSPACE : TEAM_PROJECT)
                .addKeyValue("team_work.team_id", teamId)
                .addKeyValue("team_work.cleared", endsOnDay == null)
                .addKeyValue("team_work.ends_on_day", endsOnDay)
                .addKeyValue("team_work.keep_until_day", keepUntilDay)
                .addKeyValue("team_work.versions_shortened", versionsShortened)
                .log("Changed a team work end"));
    }

    /** The references that name a work end's scope: the workspace, and the team project for a project's end. */
    private static Map<String, Object> scope(long workspaceId, @Nullable UUID teamId, boolean cleared) {
        Map<String, Object> refs = new HashMap<>();
        refs.put("workspaceId", workspaceId);
        refs.put("endScope", teamId == null ? WORKSPACE : TEAM_PROJECT);
        if (teamId != null) refs.put("teamId", teamId);
        refs.put("cleared", cleared);
        return refs;
    }

    /**
     * The keep-until of a team project's work for a submit: the earlier of the workspace's and the project's own, held
     * against a change of either until the caller's transaction ends. Null while neither has an end. The caller holds
     * the workspace and then the team first.
     */
    public @Nullable Instant holdKeepUntilForSubmit(long workspaceId, UUID teamId) {
        retention.holdForSubmit(workspaceId);
        return earlier(
                findKeepUntil(workspaceId),
                projectEnds.findEnd(workspaceId, teamId).map(this::keepUntil).orElse(null));
    }

    /** The workspace's keep-until, or null while it has no default project end. */
    public @Nullable Instant findKeepUntil(long workspaceId) {
        return retention.findDefaultProjectEnd(workspaceId).map(this::keepUntil).orElse(null);
    }

    /** How long the instance keeps work after an end, as an ISO-8601 period. */
    public String keepAfterEnd() {
        return properties.keepAfterProjectEnd().toString();
    }

    /** The earlier of two keep-untils; null only when both are. */
    public static @Nullable Instant earlier(@Nullable Instant one, @Nullable Instant other) {
        if (one == null) return other;
        if (other == null) return one;
        return one.isBefore(other) ? one : other;
    }

    /**
     * Refuses a change that ends work earlier than planned unless {@code confirmed} has the current values. The
     * caller holds the lock of the workspace's ends, so no version is submitted between the count and the change.
     */
    public void requireConfirmed(long shortened, Instant keepUntil, @Nullable TeamWorkShorteningDTO confirmed) {
        if (shortened == 0) return;
        long endedNow = keepUntil.isAfter(clock.instant()) ? 0 : shortened;
        var shortening = new TeamWorkShorteningDTO(shortened, endedNow, keepUntil);
        if (!shortening.equals(confirmed)) throw new TeamWorkRetentionShortensException(shortening);
    }

    /** An end outside this range is a typing mistake, and far dates overflow the date arithmetic. */
    public void requireSupportedEnd(LocalDate endsOn) {
        if (endsOn.isBefore(EARLIEST_PROJECT_END) || endsOn.isAfter(LATEST_PROJECT_END)) {
            throw new InvalidInputException(
                    "The end must be between " + EARLIEST_PROJECT_END + " and " + LATEST_PROJECT_END + ".");
        }
    }

    public Instant keepUntil(LocalDate endsOn) {
        return keepUntil(endsOn, properties.keepAfterProjectEnd());
    }

    /** The start of the day after the default project end plus the keep period, in UTC. */
    public static Instant keepUntil(LocalDate defaultProjectEndsOn, Period keepAfterProjectEnd) {
        return defaultProjectEndsOn
                .plus(keepAfterProjectEnd)
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant();
    }

    private TeamWorkRetentionDTO describe(long workspaceId, @Nullable LocalDate defaultProjectEndsOn) {
        return new TeamWorkRetentionDTO(
                defaultProjectEndsOn,
                defaultProjectEndsOn == null ? null : keepUntil(defaultProjectEndsOn),
                properties.keepAfterProjectEnd().toString(),
                retention.findEarliestExpiry(workspaceId));
    }

    private void holdForChange(long workspaceId) {
        holdWorkspaceForChange(workspaceId);
        holdEndsForChange(workspaceId);
    }

    /** The first lock of a change of a work end: the workspace, with the team mentoring setting read under it. */
    public void holdWorkspaceForChange(long workspaceId) {
        if (!workspaceLocks.holdActive(workspaceId)) throw teamProjectsUnavailable();
        // Read after the lock: the setting can have been turned off while this waited.
        requireTeamMentoring(workspaceId);
    }

    /**
     * The lock of the workspace's ends, which a change of the workspace's end and of each project's end takes
     * exclusively, and every submit shared. The caller holds the workspace, and for a project's end the team, first.
     */
    public void holdEndsForChange(long workspaceId) {
        retention.holdForChange(workspaceId);
    }

    public void requireTeamMentoring(long workspaceId) {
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
