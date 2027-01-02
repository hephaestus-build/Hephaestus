package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to allow-listed Slack channels. Every finder carries the {@code workspace_id} predicate the
 * tenancy {@code StatementInspector} requires.
 */
@Transactional(readOnly = true)
public interface SlackMonitoredChannelRepository extends JpaRepository<SlackMonitoredChannel, Long> {
    @Query(value = """
            SELECT server_id FROM active_connection
            WHERE workspace_id=:workspaceId AND connection_id=:connectionId AND kind='SLACK' AND provider_team_id=:teamId
            """, nativeQuery = true)
    long activeServer(long workspaceId, long connectionId, String teamId);

    Optional<SlackMonitoredChannel> findByWorkspaceIdAndSlackChannelId(Long workspaceId, String slackChannelId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM SlackMonitoredChannel c WHERE c.workspaceId=:workspaceId AND c.slackChannelId=:channelId")
    Optional<SlackMonitoredChannel> findForUpdate(
            @Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /**
     * The consent lifecycle state of one allow-listed channel, if the row exists. Read by the ingest
     * gate: a message is only persisted when this is {@link ConsentState#ACTIVE}.
     */
    @Query("SELECT c.consentState FROM SlackMonitoredChannel c WHERE c.workspaceId = :workspaceId AND"
            + " c.connectionId=:connectionId AND c.slackTeamId = :teamId AND c.slackChannelId = :slackChannelId")
    Optional<ConsentState> findConsentState(
            @Param("workspaceId") Long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("slackChannelId") String slackChannelId);

    /**
     * The consent-announcement timestamp of one allow-listed channel, if the row exists and was ever activated
     * (null before the first {@code PENDING → ACTIVE} transition stamps it). A channel without it holds no message.
     */
    @Query("SELECT c.consentAnnouncedAt FROM SlackMonitoredChannel c "
            + "WHERE c.workspaceId = :workspaceId AND c.slackTeamId = :teamId AND c.slackChannelId = :slackChannelId")
    Optional<Instant> findConsentAnnouncedAt(
            @Param("workspaceId") Long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackChannelId") String slackChannelId);

    /** All allow-listed channels for a workspace, newest-first — the admin activation control-plane listing. */
    List<SlackMonitoredChannel> findByWorkspaceIdOrderByCreatedAtDesc(Long workspaceId);

    /**
     * Data-subject / channel erasure: flip a channel's consent to {@code REVOKED} so ingestion stops
     * immediately, and forget that the channel was told who can read it. Returns the rows affected (0 when the channel was never allow-listed). The stored message
     * history is cleared separately by the caller.
     */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.lastSyncError = null, c.readersNoticeAt = null, "
            + "c.readersNoticeRequestId = null, c.readersNoticeFailed = false, c.pauseReason = null, c.archivedAt = null, "
            + "c.membersReadAt = null, c.memberLeftAt = null, c.consentState = "
            + "de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.REVOKED "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int revokeConsent(@Param("workspaceId") Long workspaceId, @Param("slackChannelId") String slackChannelId);

    /** The job start and the channel reads it is compared with must use the same clock. */
    @WorkspaceAgnostic("Reads the clock of the database and no table")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant databaseNow();

    /** Allow-listed channels for a workspace in one consent state, stalest history sync first (nulls first). */
    @Query("SELECT c FROM SlackMonitoredChannel c WHERE c.workspaceId = :workspaceId AND c.consentState ="
            + " :consentState ORDER BY c.historySyncedAt ASC NULLS FIRST, c.id ASC")
    List<SlackMonitoredChannel> findForHistorySync(
            @Param("workspaceId") Long workspaceId, @Param("consentState") ConsentState consentState);

    List<SlackMonitoredChannel> findByWorkspaceIdAndConsentState(Long workspaceId, ConsentState consentState);

    /** Every allow-listed channel for a workspace that is not terminally revoked — the metadata-refresh set. */
    List<SlackMonitoredChannel> findByWorkspaceIdAndConsentStateNot(Long workspaceId, ConsentState consentState);

    /** Advance before clearing message details. An earlier history page cannot restore them. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("UPDATE SlackMonitoredChannel c SET c.detailsGeneration=c.detailsGeneration+1 WHERE"
            + " c.workspaceId=:workspaceId AND c.slackTeamId=:teamId AND (:channel IS NULL OR"
            + " c.slackChannelId=:channel)")
    int invalidateDetails(long workspaceId, String teamId, @Nullable String channel);

    /** The start of the current monitoring period, independent of completed history windows. */
    @Query("SELECT c.ingestAfter FROM SlackMonitoredChannel c WHERE c.workspaceId=:workspaceId AND"
            + " c.slackChannelId=:channelId AND c.consentAnnouncedAt IS NOT NULL")
    Optional<Instant> readIngestAfter(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /**
     * Advance a channel's history-reconciliation watermark after a completed sync window. Separate from the entity
     * setters so the sync never has to hold a managed entity across its (long, rate-limited) fetch loop.
     * A late window cannot lower the floor set by a subsequent activation or resume.
     */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.lastHistorySyncedTs = :lastTs, c.historySyncedAt = :syncedAt,"
            + " c.lastSyncError = null WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId"
            + " AND c.consentState ="
            + " de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE AND"
            + " (c.lastHistorySyncedTs IS NULL OR c.lastHistorySyncedTs <= :lastTs)")
    int advanceHistoryWatermark(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("lastTs") String lastTs,
            @Param("syncedAt") Instant syncedAt);

    /** Record how far the check of older stored messages got in its current pass. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.historyCheckCursorTs = :cursorTs "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int recordHistoryCheckCursor(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("cursorTs") String cursorTs);

    /** End a full pass of the check of older stored messages, so the next pass starts again at the watermark. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.historyCheckCursorTs = null, c.historyCheckedAt = :checkedAt "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int completeHistoryCheck(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("checkedAt") Instant checkedAt);

    /** Put a channel whose check failed behind the others; its cursor stays, so its next turn retries the same day. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.historyCheckedAt = :deferredAt "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int deferHistoryCheck(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("deferredAt") Instant deferredAt);

    /** Widen the part of this channel's history that may be incomplete; it never narrows. */
    @Modifying
    @Transactional
    @Query(
            value = "UPDATE slack.channel SET history_gap_ts = GREATEST(history_gap_ts, :gapTs) "
                    + "WHERE workspace_id = :workspaceId AND slack_channel_id = :slackChannelId",
            nativeQuery = true)
    int recordHistoryGap(
            @Param("workspaceId") long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("gapTs") String gapTs);

    /**
     * Replaces the pending gap of an activation with what its first completed window left unread. A resume moves the
     * watermark, so its own gap stays.
     */
    @Modifying
    @Transactional
    @Query(
            value = "UPDATE slack.channel SET history_gap_ts = CAST(:gapTs AS varchar) "
                    + "WHERE workspace_id = :workspaceId AND slack_channel_id = :slackChannelId "
                    + "AND last_history_synced_ts = :watermark",
            nativeQuery = true)
    int closeFirstHistoryWindow(
            @Param("workspaceId") long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("watermark") String watermark,
            @Param("gapTs") @Nullable String gapTs);

    /** Put a channel whose history sync failed behind the others; its watermark stays, so its next turn retries. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.historySyncedAt = :deferredAt "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int deferHistorySync(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("deferredAt") Instant deferredAt);

    @Modifying
    @Transactional
    @Query(
            "UPDATE SlackMonitoredChannel c SET c.lastSyncError = :error "
                    + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId AND c.consentState = "
                    + "de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE")
    int recordHistorySyncError(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("error") String error);

    /** Heal a stale channel name (Slack {@code channel_rename}, or the metadata refresh). */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMonitoredChannel c SET c.channelName = :channelName "
            + "WHERE c.workspaceId = :workspaceId AND c.slackChannelId = :slackChannelId")
    int updateChannelName(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("channelName") String channelName);

    String ACTIVE_TEAM =
            " FROM SlackMonitoredChannel c WHERE c.workspaceId = :workspaceId AND c.connectionId = :connectionId AND c.slackTeamId = :teamId "
                    + "AND c.consentState = ACTIVE AND c.consentAnnouncedAt IS NOT NULL AND c.ingestAfter IS NOT NULL ";
    String UNREAD = "c.historySyncedAt IS NULL AND c.lastSyncError IS NULL";

    @Query("SELECT count(c) > 0" + ACTIVE_TEAM + "AND " + UNREAD)
    boolean existsWaiting(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId);

    @Query("SELECT c" + ACTIVE_TEAM + "AND ((" + UNREAD + ") OR c.historySyncedAt >= :startedAt) ORDER BY c.id")
    List<SlackMonitoredChannel> findWaiting(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("startedAt") @Nullable Instant startedAt);

    /** A pause followed by a resume starts a different monitoring period, even on the same row. */
    @Query("SELECT count(c) > 0 FROM SlackMonitoredChannel c WHERE c.workspaceId = :workspaceId AND c.id = :id "
            + "AND c.connectionId = :connectionId AND c.slackTeamId = :teamId "
            + "AND c.consentState = ACTIVE AND c.ingestAfter = :ingestAfter")
    boolean existsActivePeriod(
            @Param("workspaceId") long workspaceId,
            @Param("id") long id,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("ingestAfter") Instant ingestAfter);

    /**
     * Shares one allow-list row, so a change of its consent and each erasure of the channel wait for a write under it. Empty
     * when the row is gone.
     */
    @Query(
            value = "SELECT id FROM slack.channel WHERE workspace_id = :workspaceId"
                    + " AND slack_channel_id = :channelId FOR SHARE",
            nativeQuery = true)
    Optional<Long> holdForWrite(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /**
     * Locks every allow-list row of the workspace, in id order, before a workspace erasure takes the context fence:
     * a channel erasure locks its row first too.
     */
    @Query(
            value = "SELECT id FROM slack.channel WHERE workspace_id = :workspaceId ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<Long> lockByWorkspaceId(@Param("workspaceId") long workspaceId);

    /** The caller holds the channel lock. No team can inherit rows of a previous setup. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM slack.channel
        WHERE workspace_id=:workspaceId AND slack_channel_id=:channelId AND slack_team_id=:teamId
          AND connection_id IS NULL AND consent_state='REVOKED'
          AND NOT EXISTS (SELECT 1 FROM slack.message WHERE workspace_id=:workspaceId AND slack_channel_id=:channelId)
          AND NOT EXISTS (SELECT 1 FROM slack.thread WHERE workspace_id=:workspaceId AND slack_channel_id=:channelId)
        """, nativeQuery = true)
    int discardUnbound(long workspaceId, String channelId, String teamId);

    /** Workspace purge: delete every allow-list row for one workspace. */
    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceId(Long workspaceId);

    /** Scoped row count for a workspace. */
    long countByWorkspaceId(Long workspaceId);

    /** Scoped count by lifecycle state, used by App Home to show whether channel context is actually active. */
    long countByWorkspaceIdAndSlackTeamIdAndConsentState(
            Long workspaceId, String slackTeamId, ConsentState consentState);
}
