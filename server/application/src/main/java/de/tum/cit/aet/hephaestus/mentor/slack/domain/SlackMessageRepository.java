package de.tum.cit.aet.hephaestus.mentor.slack.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to ingested Slack messages. Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires.
 */
public interface SlackMessageRepository extends JpaRepository<SlackMessage, Long> {

    /**
     * Whether a stored message may be read at all: tenant, the team of the active connection, an active channel consent,
     * not tombstoned, its author not opted out, and not erased. The one home of these clauses for every reader. The
     * caller asks {@code SlackConnections} for the active team first. Without one, nothing may be read.
     */
    String MESSAGE_VISIBILITY_GUARD = """
          AND m.workspaceId=:workspaceId AND c.workspaceId=:workspaceId AND m.slackTeamId=c.slackTeamId
          AND m.slackTeamId=:activeTeamId
          AND c.consentState=de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMonitoredChannel.ConsentState.ACTIVE
          AND m.deletedAt IS NULL AND m.text IS NOT NULL AND NOT EXISTS
            (SELECT 1 FROM SlackParticipantConsent p WHERE p.workspaceId=:workspaceId
             AND p.slackUserId=m.authorSlackUserId AND p.ingestionOptedOut=TRUE)
          AND NOT EXISTS (
            SELECT 1 FROM IdentityRestriction s, IdentityProvider provider
            WHERE s.kind=de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestriction.Kind.ERASED AND s.providerId=provider.id
              AND provider.type=de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType.SLACK
              AND provider.serverUrl='https://slack.com'
              AND s.providerUserKey=m.authorSlackUserId AND s.providerTeamId=m.slackTeamId)
        """;

    /** Every read by or for AI also honours the author's AI choice. */
    String MESSAGE_AI_CONSENT_GUARD = """
          AND NOT EXISTS (
            SELECT 1 FROM Identity i, IdentityProvider p, Account a
            WHERE i.providerId=p.id AND i.account.id=a.id
              AND p.type=de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType.SLACK
              AND p.serverUrl='https://slack.com' AND i.providerUserKey=m.authorSlackUserId AND i.providerTeamId=m.slackTeamId
              AND a.aiChoice=de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice.NO_AI)
        """;

    /** The guard of every message read by or for AI: payloads, capture, conversation and readability. */
    String MESSAGE_READ_GUARD = MESSAGE_VISIBILITY_GUARD + MESSAGE_AI_CONSENT_GUARD;

    @Query("""
        SELECT m.id AS id, m.slackChannelId AS slackChannelId, m.slackTs AS slackTs,
          m.slackThreadTs AS slackThreadTs, m.authorAccountId AS authorAccountId, m.slackTeamId AS slackTeamId, m.authorSlackUserId AS authorSlackUserId,
          m.text AS text, m.ingestedAt AS ingestedAt
        FROM SlackMessage m JOIN SlackMonitoredChannel c
          ON c.workspaceId=m.workspaceId AND c.slackChannelId=m.slackChannelId
        WHERE m.workspaceId=:workspaceId
        """ + MESSAGE_READ_GUARD + " ORDER BY m.slackChannelId,m.slackTs,m.id")
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<WorkspaceMessage> streamWorkspaceMessages(
            @Param("workspaceId") long workspaceId, @Param("activeTeamId") String activeTeamId);

    /** Scalar projection keeps the full-folder stream out of Hibernate's managed-entity cache. */
    interface WorkspaceMessage {
        String getSlackTeamId();

        @Nullable
        String getAuthorSlackUserId();

        Long getId();

        String getSlackChannelId();

        String getSlackTs();

        @Nullable
        String getSlackThreadTs();

        @Nullable
        Long getAuthorAccountId();

        @Nullable
        String getText();

        Instant getIngestedAt();
    }

    @Query("""
        SELECT COUNT(m)>0 FROM SlackMessage m JOIN SlackMonitoredChannel c
          ON c.workspaceId=m.workspaceId AND c.slackChannelId=m.slackChannelId
        WHERE m.workspaceId=:workspaceId AND m.slackChannelId=:channelId AND m.slackTs=:messageTs
        """ + MESSAGE_READ_GUARD)
    boolean isMessageReadable(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("messageTs") String messageTs);

    boolean existsByWorkspaceIdAndSlackChannelIdAndSlackTs(Long workspaceId, String slackChannelId, String slackTs);

    /** Retention sweep: delete messages only for thread aggregates selected as aged. */
    @Modifying
    @Transactional
    @Query(value = """
        DELETE FROM slack_message m
         USING slack_thread t
         WHERE m.workspace_id = :workspaceId
           AND t.workspace_id = :workspaceId
           AND t.id IN (:threadIds)
           AND m.slack_channel_id = t.slack_channel_id
           AND COALESCE(m.slack_thread_ts, m.slack_ts) = t.slack_thread_ts
        """, nativeQuery = true)
    int deleteByWorkspaceIdAndThreadIds(
            @Param("workspaceId") long workspaceId, @Param("threadIds") Collection<Long> threadIds);

    long deleteByWorkspaceId(Long workspaceId);

    /**
     * Channel erasure: delete every ingested message of one channel promptly (not waiting for the 180-day
     * retention sweep) when its consent is withdrawn. Idempotent (returns 0 when the channel had nothing ingested).
     */
    long deleteByWorkspaceIdAndSlackChannelId(Long workspaceId, String slackChannelId);

    /**
     * Person erasure (opt-out / account hard-delete): delete every message this workspace stored that is authored by
     * one member — matched on the {@code author_account_id} firewall stamp, so only that individual's messages go and
     * co-authors on the same channels/threads are untouched. Idempotent (0 when the member authored nothing).
     */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM slack_message WHERE workspace_id = :workspaceId AND author_account_id = :memberId",
            nativeQuery = true)
    int deleteByWorkspaceIdAndAuthorAccountId(@Param("workspaceId") long workspaceId, @Param("memberId") long memberId);

    @Modifying
    @Transactional
    @Query(
            value =
                    "DELETE FROM slack_message WHERE workspace_id = :workspaceId AND author_slack_user_id = :slackUserId",
            nativeQuery = true)
    int deleteByWorkspaceIdAndAuthorSlackUserId(
            @Param("workspaceId") long workspaceId, @Param("slackUserId") String slackUserId);

    long countByWorkspaceId(Long workspaceId);

    /**
     * Retention-sweep fan-out: every workspace that currently has at least one ingested message. Native +
     * unscoped by design (the {@link SlackRetentionSweeper}
     * runs {@code @WorkspaceAgnostic}, so the tenancy {@code StatementInspector} treats this as exempt). Callers
     * outside a bypass scope will trip the inspector — that is intentional.
     */
    @Query(value = "SELECT DISTINCT workspace_id FROM slack_message", nativeQuery = true)
    List<Long> findDistinctWorkspaceIds();

    /**
     * Idempotent ingest: insert the rendered message and no-op on the unique
     * {@code (workspace_id, slack_channel_id, slack_ts)} conflict (Slack retries un-acked events). INSERTs are
     * exempt from the tenancy predicate check. Returns the number of rows actually inserted (0 on a duplicate).
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts, slack_thread_ts, author_slack_user_id, author_account_id, text, ingested_at)
        VALUES (:workspaceId, :slackTeamId, :slackChannelId, :slackTs, :slackThreadTs, :authorSlackUserId, :authorAccountId, :text, now())
        ON CONFLICT (workspace_id, slack_channel_id, slack_ts) DO NOTHING
        """, nativeQuery = true)
    int insertIfAbsent(
            @Param("workspaceId") long workspaceId,
            @Param("slackTeamId") String slackTeamId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs,
            @Param("slackThreadTs") @Nullable String slackThreadTs,
            @Param("authorSlackUserId") @Nullable String authorSlackUserId,
            @Param("authorAccountId") @Nullable Long authorAccountId,
            @Param("text") @Nullable String text);

    /** The stored row of a Slack message, for the log of an edit or a deletion that erasure recovery reapplies. */
    @Query(
            "SELECT m.id FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :slackChannelId AND m.slackTs = :slackTs")
    Optional<Long> findIdOf(
            @Param("workspaceId") long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs);

    /** Erasure recovery: tombstones again a restored message that its author deleted in Slack. */
    @Modifying
    @Transactional
    @Query(
            "UPDATE SlackMessage m SET m.text = NULL, m.deletedAt = :now WHERE m.workspaceId = :workspaceId AND m.id = :id AND m.deletedAt IS NULL")
    int tombstoneAgain(@Param("workspaceId") long workspaceId, @Param("id") long id, @Param("now") Instant now);

    /**
     * Erasure recovery: erases the restored words of a message that its author edited in Slack. Without an edit time,
     * the next history read of its channel stores the words that Slack shows then ({@link #applyEdit}).
     */
    @Modifying
    @Transactional
    @Query(
            "UPDATE SlackMessage m SET m.text = NULL, m.editedAt = NULL WHERE m.workspaceId = :workspaceId AND m.id = :id AND m.deletedAt IS NULL AND m.text IS NOT NULL")
    int eraseEditedText(@Param("workspaceId") long workspaceId, @Param("id") long id);

    /**
     * Whether the stored message is tombstoned, holding its row against a concurrent tombstone. Empty when the store
     * never stored it: the mentor's dispatch fence then has no tombstone to refuse on.
     */
    @Query(value = """
        SELECT deleted_at IS NOT NULL FROM slack_message
        WHERE workspace_id = :workspaceId AND slack_channel_id = :slackChannelId AND slack_ts = :slackTs
        FOR SHARE
        """, nativeQuery = true)
    Optional<Boolean> shareTombstoned(
            @Param("workspaceId") long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs);

    /**
     * Slack {@code message_deleted} tombstone (GDPR Art. 17), durable against out-of-order delivery: UPSERT a
     * contentless tombstone (stamp {@code deleted_at}, {@code text = NULL}). On an already-ingested row it tombstones
     * it in place; if the delete raced ahead of a NAK-redelivered base insert, it writes the tombstone first so the
     * later {@link #insertIfAbsent} ({@code ON CONFLICT DO NOTHING}) cannot resurrect the deleted content. INSERTs are
     * exempt from the tenancy predicate check; the caller applies the same channel-consent gates as
     * ingest, so this only ever writes for an ACTIVE, in-window channel. Returns rows affected (always 1).
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts, text, deleted_at, ingested_at)
        VALUES (:workspaceId, :slackTeamId, :slackChannelId, :slackTs, NULL, :now, now())
        ON CONFLICT (workspace_id, slack_channel_id, slack_ts) DO UPDATE SET deleted_at = :now, text = NULL
        """, nativeQuery = true)
    int tombstone(
            @Param("workspaceId") long workspaceId,
            @Param("slackTeamId") String slackTeamId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs,
            @Param("now") Instant now);

    /**
     * The stored messages that are not tombstoned and whose thread root lies in the range, ends included: what a
     * complete read of that range must return for each to still exist in Slack.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackLiveMessage(m.slackTs, m.slackThreadTs)
        FROM SlackMessage m
        WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND m.deletedAt IS NULL
          AND COALESCE(m.slackThreadTs, m.slackTs) >= :oldest AND COALESCE(m.slackThreadTs, m.slackTs) <= :latest
        """)
    List<SlackLiveMessage> findLiveInThreadRange(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("oldest") String oldest,
            @Param("latest") String latest);

    /** The {@code ts} of the oldest message that the channel still holds. */
    @Query(
            "SELECT MIN(m.slackTs) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND m.deletedAt IS NULL")
    @Nullable
    String findOldestLiveTs(@Param("workspaceId") long workspaceId, @Param("channelId") String channelId);

    /**
     * Slack {@code message_changed}: replace the rendered {@code text} with the edited body and stamp
     * {@code edited_at}. Scoped JPQL UPDATE carrying the {@code workspace_id} predicate. Never resurrects a
     * tombstoned row ({@code deleted_at IS NULL} guard), and never replaces a later edit with an older or redelivered
     * one ({@code edited_at} guard). Returns rows affected — a {@code 0} lets
     * {@code SlackIngestService.editMessage} tell a tombstoned or newer row (present, skip) from a not-yet-ingested
     * one (re-ingest the edited body through the full consent stack), making edits durable against out-of-order
     * delivery at parity with the tombstone.
     */
    @Modifying
    @Transactional
    @Query(
            "UPDATE SlackMessage m SET m.text = :text, m.editedAt = :editedAt WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :slackChannelId AND m.slackTs = :slackTs AND m.deletedAt IS NULL AND (m.editedAt IS NULL OR m.editedAt < :editedAt)")
    int applyEdit(
            @Param("workspaceId") Long workspaceId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs,
            @Param("text") @Nullable String text,
            @Param("editedAt") Instant editedAt);

    /**
     * Agent-owned {@code ThreadProjection} SPI: the non-tombstoned turns of one thread (root
     * {@code slack_ts = threadTs} + replies {@code slack_thread_ts = threadTs}), oldest first, with the author's
     * linked login/name resolved via an ad-hoc {@code LEFT JOIN} on {@code User} (no FK — {@code authorAccountId} is
     * a scalar firewall stamp). Consent-gated on the SAME read as the message fetch (not only on a prior thread
     * scan): {@code c.consentState = ACTIVE} is a join predicate here, so a channel paused/revoked between enqueue
     * and execution — or on a retry — yields zero rows atomically with the read, never a stale/leaked message.
     * Workspace-pinned.
     *
     * @param pageable caller passes {@code PageRequest.of(0, limit)} for the per-thread message cap
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackThreadMessageRow(
            m.slackTs, m.slackTeamId, m.authorSlackUserId, m.authorAccountId, NULL, a.displayName, m.text, m.editedAt
        )
        FROM SlackMessage m
        JOIN SlackMonitoredChannel c ON c.workspaceId = m.workspaceId AND c.slackChannelId = m.slackChannelId
        LEFT JOIN Account a ON a.id = m.authorAccountId
        WHERE m.workspaceId = :workspaceId
          AND m.slackChannelId = :channelId
          AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs)
        """ + MESSAGE_READ_GUARD + " ORDER BY m.slackTs ASC")
    List<SlackThreadMessageRow> findThreadMessages(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs,
            Pageable pageable);

    /** The send times of every live turn of one thread, oldest first, whether or not the turn may be read. */
    @Query(
            "SELECT m.slackTs FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND m.deletedAt IS NULL ORDER BY m.slackTs ASC")
    List<String> findLiveTurnTimestamps(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    @Query("""
        SELECT COUNT(m) FROM SlackMessage m JOIN SlackMonitoredChannel c
          ON c.workspaceId=m.workspaceId AND c.slackChannelId=m.slackChannelId
        WHERE m.workspaceId=:workspaceId AND m.slackChannelId=:channelId
          AND (m.slackThreadTs=:threadTs OR m.slackTs=:threadTs)
        """ + MESSAGE_READ_GUARD)
    long countReadableTurns(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /**
     * The turns of one thread that pass every visibility clause, whatever their authors' AI choice. A count only, never
     * a body: a human recorded standing counts by it, and {@code ThreadProjection} tells by it a turn that only the
     * author's AI choice hides.
     */
    @Query("""
        SELECT COUNT(m) FROM SlackMessage m JOIN SlackMonitoredChannel c
          ON c.workspaceId=m.workspaceId AND c.slackChannelId=m.slackChannelId
        WHERE m.workspaceId=:workspaceId AND m.slackChannelId=:channelId
          AND (m.slackThreadTs=:threadTs OR m.slackTs=:threadTs)
        """ + MESSAGE_VISIBILITY_GUARD)
    long countVisibleTurns(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /**
     * Turns of one thread whose earlier words erasure recovery erased ({@link #eraseEditedText}): they have no words
     * until a history read of the channel stores Slack's.
     */
    @Query(
            "SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND m.deletedAt IS NULL AND m.text IS NULL")
    long countWordlessTurns(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /** Agent-owned {@code ThreadCandidateSource} SPI: count of non-tombstoned turns in one thread, workspace-pinned. */
    @Query(
            "SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND m.deletedAt IS NULL")
    long countLiveTurns(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /**
     * Agent-owned {@code ThreadCandidateSource} SPI: count of non-tombstoned turns in one thread whose
     * {@code slack_ts} is strictly greater than {@code watermark} (lexicographic — the same Slack-{@code ts}
     * ordering invariant {@link SlackThreadRepository#upsertOnMessage} relies on), workspace-pinned.
     */
    @Query(
            "SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND m.deletedAt IS NULL AND m.slackTs > :watermark")
    long countLiveTurnsSince(
            @Param("workspaceId") long workspaceId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs,
            @Param("watermark") String watermark);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Verified account absorption moves its author references across every workspace")
    @Query(
            value = "UPDATE slack_message SET author_account_id=:claimed WHERE author_account_id=:unclaimed",
            nativeQuery = true)
    int absorbAuthorAccount(@Param("claimed") long claimedAccountId, @Param("unclaimed") long unclaimedAccountId);

    @WorkspaceAgnostic("Account absorption verifies source references before removing source memberships")
    boolean existsByAuthorAccountId(Long accountId);
}
