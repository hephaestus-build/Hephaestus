package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to ingested Slack messages. Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires.
 */
@Transactional(readOnly = true)
public interface SlackMessageRepository extends JpaRepository<SlackMessage, Long> {

    /**
     * Whether a stored message may be read at all: tenant, the team of the active connection, an active channel consent,
     * not tombstoned, its author not opted out, and not erased. The one home of these clauses for every reader. The
     * caller asks {@code ActiveConnections.MessageTeams} for the active team first. Without one, nothing may be read.
     */
    String VISIBLE_ON_CHANNEL = """
          AND m.workspace_id=:workspaceId AND c.workspace_id=:workspaceId AND m.connection_id=c.connection_id AND m.slack_team_id=c.slack_team_id
          AND c.consent_state='ACTIVE'
          AND m.deleted_at IS NULL AND m.text IS NOT NULL
          AND NOT EXISTS (
            SELECT 1 FROM slack.participant_consent p WHERE p.workspace_id=:workspaceId
              AND p.slack_user_id=m.author_slack_user_id AND p.slack_team_id=m.slack_team_id
              AND (p.ingestion_opted_out OR CASE WHEN m.slack_ts ~ '^[0-9]{10}[.][0-9]{6}$'
                  THEN CAST(m.slack_ts AS numeric)<=extract(epoch FROM p.decided_at) ELSE true END))
          AND NOT EXISTS (
            SELECT 1 FROM person_view person JOIN integration_server_view provider ON person.server_id=provider.id
            WHERE provider.type='SLACK' AND provider.server_url='https://slack.com'
              AND person.provider_user_key=m.author_slack_user_id AND person.provider_team_id=m.slack_team_id
              AND person.refuses_records)
        """;

    String MESSAGE_VISIBILITY_GUARD = " AND m.slack_team_id=:activeTeamId " + VISIBLE_ON_CHANNEL;

    /** Whether the author of a stored message chose No AI. It counts also after they removed the link to Slack. */
    String AUTHOR_CHOSE_NO_AI = """
          EXISTS (
            SELECT 1 FROM person_view person JOIN integration_server_view provider ON person.server_id=provider.id
              JOIN account_view chosen ON chosen.account_id=person.account_id
            WHERE provider.type='SLACK' AND provider.server_url='https://slack.com'
              AND person.provider_user_key=m.author_slack_user_id AND person.provider_team_id=m.slack_team_id
              AND chosen.refuses_ai)
        """;

    /**
     * The guard of a read by or for AI that skips the message of an author who chose No AI: the workspace stream and
     * the readability checks. {@link #findThreadMessages} keeps such a turn and leaves out its text instead.
     */
    String MESSAGE_READ_GUARD = MESSAGE_VISIBILITY_GUARD + " AND NOT " + AUTHOR_CHOSE_NO_AI;

    @Query(value = """
        SELECT m.id AS id, m.slack_channel_id AS slackChannelId, m.slack_ts AS slackTs,
          m.slack_thread_ts AS slackThreadTs, m.author_account_id AS authorAccountId, m.slack_team_id AS slackTeamId,
          m.author_slack_user_id AS authorSlackUserId, m.text AS text, m.ingested_at AS ingestedAt
        FROM slack.message m JOIN slack.channel c
          ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE m.workspace_id=:workspaceId AND m.connection_id=:connectionId
        """ + MESSAGE_READ_GUARD + " ORDER BY m.slack_channel_id,m.slack_ts,m.id", nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<WorkspaceMessage> streamWorkspaceMessages(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("activeTeamId") String activeTeamId);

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

    @Query(value = """
        SELECT COUNT(*)>0 FROM slack.message m JOIN slack.channel c
          ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE m.workspace_id=:workspaceId AND m.slack_channel_id=:channelId AND m.slack_ts=:messageTs AND m.connection_id=:connectionId
        """ + MESSAGE_READ_GUARD, nativeQuery = true)
    boolean isMessageReadable(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("messageTs") String messageTs);

    boolean existsByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackTs(
            Long workspaceId, String teamId, String slackChannelId, String slackTs);

    boolean existsByWorkspaceIdAndSlackChannelIdAndSlackTs(Long workspaceId, String slackChannelId, String slackTs);

    /** Retention sweep: delete messages only for thread aggregates selected as aged. */
    @Modifying
    @Transactional
    @Query(value = """
        DELETE FROM slack.message m
         USING slack.thread t
         WHERE m.workspace_id = :workspaceId
           AND t.workspace_id = :workspaceId
           AND t.id IN (:threadIds)
           AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND m.slack_team_id = t.slack_team_id AND m.slack_channel_id = t.slack_channel_id
           AND COALESCE(m.slack_thread_ts, m.slack_ts) = t.slack_thread_ts
        """, nativeQuery = true)
    int deleteByWorkspaceIdAndThreadIds(
            @Param("workspaceId") long workspaceId, @Param("threadIds") Collection<Long> threadIds);

    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceId(Long workspaceId);

    /**
     * Channel erasure: delete every ingested message of one channel promptly (without waiting for the
     * retention sweep) when its consent is withdrawn. Idempotent (returns 0 when the channel had nothing ingested).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    long deleteByWorkspaceIdAndSlackChannelId(Long workspaceId, String slackChannelId);

    /** The threads that hold a message of this person, each with the first of these messages. */
    @NativeQuery("""
            SELECT d.item_id AS "itemId", min(m.slack_ts) AS "firstTs" FROM slack.message m
            JOIN slack.thread d ON d.workspace_id = m.workspace_id AND d.connection_id = m.connection_id
                AND d.slack_team_id = m.slack_team_id AND d.slack_channel_id = m.slack_channel_id
                AND d.slack_thread_ts = coalesce(m.slack_thread_ts, m.slack_ts)
            WHERE m.workspace_id = :workspaceId AND m.slack_team_id = :teamId
                AND (m.author_slack_user_id = CAST(:slackUserId AS text)
                    OR m.author_account_id = CAST(:accountId AS bigint))
            GROUP BY d.item_id
            """)
    List<Written> findThreadsWrittenIn(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackUserId") @Nullable String slackUserId,
            @Param("accountId") @Nullable Long accountId);

    interface Written {
        long getItemId();

        String getFirstTs();
    }

    /**
     * Person erasure (opt-out / account hard-delete): delete every message this workspace stored that is authored by
     * one member — matched on the {@code author_account_id} firewall stamp, so only that individual's messages go and
     * co-authors on the same channels/threads are untouched. Idempotent (0 when the member authored nothing).
     */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM slack.message WHERE workspace_id = :workspaceId AND slack_team_id=:teamId AND"
                    + " author_account_id = :memberId",
            nativeQuery = true)
    int deleteByWorkspaceIdAndSlackTeamIdAndAuthorAccountId(
            @Param("workspaceId") long workspaceId, @Param("teamId") String teamId, @Param("memberId") long memberId);

    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM slack.message WHERE workspace_id = :workspaceId AND slack_team_id=:teamId AND"
                    + " author_slack_user_id = :slackUserId",
            nativeQuery = true)
    int deleteByWorkspaceIdAndSlackTeamIdAndAuthorSlackUserId(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackUserId") String slackUserId);

    long countByWorkspaceId(Long workspaceId);

    /** How many messages each channel of a Slack team holds, less those deleted in Slack. */
    @Query("""
        SELECT m.slackChannelId AS channelId, count(m) AS messages FROM SlackMessage m
        WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND m.deletedAt IS NULL
        GROUP BY m.slackChannelId
        """)
    List<ChannelMessages> countByChannel(@Param("workspaceId") long workspaceId, @Param("teamId") String teamId);

    interface ChannelMessages {
        String getChannelId();

        long getMessages();
    }

    /**
     * Retention-sweep fan-out: every workspace that currently has at least one ingested message. Native +
     * unscoped by design (the {@link SlackRetentionSweeper}
     * runs {@code @WorkspaceAgnostic}, so the tenancy {@code StatementInspector} treats this as exempt). Callers
     * outside a bypass scope will trip the inspector — that is intentional.
     */
    @Query(value = "SELECT DISTINCT workspace_id FROM slack.message", nativeQuery = true)
    List<Long> findDistinctWorkspaceIds();

    /**
     * Idempotent ingest: insert the rendered message and no-op on the unique
     * {@code (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts)} conflict (Slack retries un-acked events). INSERTs are
     * exempt from the tenancy predicate check. Returns the number of rows actually inserted (0 on a duplicate).
     */
    @Modifying
    @Transactional
    @Query(value = """
        INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts, slack_thread_ts, author_slack_user_id, author_account_id, text, ingested_at)
        VALUES (:workspaceId, (SELECT connection_id FROM slack.channel
                WHERE workspace_id=:workspaceId AND slack_team_id=:slackTeamId AND slack_channel_id=:slackChannelId),
            :slackTeamId, :slackChannelId, :slackTs, :slackThreadTs, :authorSlackUserId, :authorAccountId, :text, now())
        ON CONFLICT (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts) DO NOTHING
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

    /** Which of the messages the thread still holds, including messages without words. */
    @Query(value = """
        SELECT m.id FROM slack.thread t JOIN slack.message m
          ON m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
            AND (m.slack_thread_ts=t.slack_thread_ts OR m.slack_ts=t.slack_thread_ts)
        WHERE t.workspace_id=:workspaceId AND m.workspace_id=:workspaceId AND t.id=:threadId
          AND m.id IN (:ids) AND m.deleted_at IS NULL
        """, nativeQuery = true)
    List<Long> findPresentInThread(
            @Param("workspaceId") long workspaceId, @Param("threadId") long threadId, @Param("ids") Set<Long> ids);

    interface Address {
        String getSlackTeamId();

        String getSlackChannelId();

        String getSlackTs();
    }

    @Query("SELECT m.slackTeamId AS slackTeamId,m.slackChannelId AS slackChannelId,m.slackTs AS slackTs FROM"
            + " SlackMessage m WHERE m.workspaceId=:workspaceId AND m.id=:messageId")
    Optional<Address> address(long workspaceId, long messageId);

    /** The stored row of a Slack message, for the log of an edit or a deletion that erasure recovery reapplies. */
    @Query("SELECT m.id FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND"
            + " m.slackChannelId = :slackChannelId AND m.slackTs = :slackTs")
    Optional<Long> findIdOf(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs);

    /** Erasure recovery: tombstones again a restored message that its author deleted in Slack. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMessage m SET m.text = NULL, m.currentDetails = NULL, m.deletedAt = :now WHERE m.workspaceId"
            + " = :workspaceId AND m.id = :id AND m.deletedAt IS NULL")
    int tombstoneAgain(@Param("workspaceId") long workspaceId, @Param("id") long id, @Param("now") Instant now);

    /**
     * Erasure recovery: erases the restored words of a message that its author edited in Slack. Without an edit time,
     * the next history read of its channel stores the words that Slack shows then ({@link #applyEdit}).
     */
    @Modifying
    @Transactional
    @Query("UPDATE SlackMessage m SET m.text = NULL, m.currentDetails = NULL, m.editedAt = NULL WHERE m.workspaceId ="
            + " :workspaceId AND m.id = :id AND m.deletedAt IS NULL AND m.text IS NOT NULL")
    int eraseEditedText(@Param("workspaceId") long workspaceId, @Param("id") long id);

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
        INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts, text, deleted_at, ingested_at)
        VALUES (:workspaceId, (SELECT connection_id FROM slack.channel
                WHERE workspace_id=:workspaceId AND slack_team_id=:slackTeamId AND slack_channel_id=:slackChannelId),
            :slackTeamId, :slackChannelId, :slackTs, NULL, :now, now())
        ON CONFLICT (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts) DO UPDATE SET deleted_at = :now, text = NULL, current_details=NULL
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
        SELECT new de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackLiveMessage(m.slackTs, m.slackThreadTs)
        FROM SlackMessage m
        WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND m.slackChannelId = :channelId AND m.deletedAt IS NULL
          AND COALESCE(m.slackThreadTs, m.slackTs) >= :oldest AND COALESCE(m.slackThreadTs, m.slackTs) <= :latest
        """)
    List<SlackLiveMessage> findLiveInThreadRange(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("oldest") String oldest,
            @Param("latest") String latest);

    /** The same for what Hephaestus wrote, which is kept with the thread of its question. */
    @Query(value = """
        SELECT o.said->>'ts' AS "ts", o.said->>'root' AS "root"
        FROM slack.thread t CROSS JOIN jsonb_array_elements(t.own_messages) AS o(said)
        WHERE t.workspace_id=:workspaceId AND t.slack_team_id=:teamId AND t.slack_channel_id=:channelId
          AND o.said->>'root'>=:oldest AND o.said->>'root'<=:latest
        """, nativeQuery = true)
    List<OwnKey> findOwnInThreadRange(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("oldest") String oldest,
            @Param("latest") String latest);

    interface OwnKey {
        String getTs();

        String getRoot();
    }

    /** The {@code ts} of the oldest message that the channel still holds. */
    @Query("SELECT MIN(m.slackTs) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId"
            + " AND m.slackChannelId = :channelId AND m.deletedAt IS NULL")
    @Nullable
    String findOldestLiveTs(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId);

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
    @Query("UPDATE SlackMessage m SET m.text = :text, m.currentDetails = NULL, m.editedAt = :editedAt WHERE"
            + " m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND m.slackChannelId = :slackChannelId"
            + " AND m.slackTs = :slackTs AND m.deletedAt IS NULL AND (m.editedAt IS NULL OR m.editedAt <"
            + " :editedAt)")
    int applyEdit(
            @Param("workspaceId") Long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackChannelId") String slackChannelId,
            @Param("slackTs") String slackTs,
            @Param("text") @Nullable String text,
            @Param("editedAt") Instant editedAt);

    record DetailsMonitor(String teamId, String channel, long connection, UUID epoch, Instant floor, long generation) {}

    record ObservedMessage(
            String ts, String author, String body, @Nullable Instant edited) {}

    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.message m SET current_details=CAST(:details AS jsonb)
        FROM (SELECT * FROM slack.channel WHERE workspace_id=:workspaceId
          AND slack_team_id=:#{#monitor.teamId()} AND slack_channel_id=:#{#monitor.channel()} AND connection_id=:#{#monitor.connection()}
          AND consent_state='ACTIVE' AND consent_announcement_id=:#{#monitor.epoch()} AND ingest_after=:#{#monitor.floor()}
          AND details_generation=:#{#monitor.generation()} FOR SHARE) c
        WHERE m.workspace_id=:workspaceId AND m.slack_team_id=:#{#monitor.teamId()} AND m.slack_channel_id=:#{#monitor.channel()}
          AND m.connection_id=c.connection_id AND m.slack_ts=:#{#message.ts()} AND m.author_slack_user_id=:#{#message.author()} AND m.deleted_at IS NULL
          AND m.text=:#{#message.body()} AND m.edited_at IS NOT DISTINCT FROM CAST(:#{#message.edited()} AS timestamptz)
          AND m.current_details IS DISTINCT FROM CAST(:details AS jsonb)
        """, nativeQuery = true)
    int replaceDetails(long workspaceId, DetailsMonitor monitor, ObservedMessage message, @Nullable String details);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("UPDATE SlackMessage m SET m.currentDetails=NULL WHERE m.workspaceId=:workspaceId AND"
            + " m.slackTeamId=:teamId AND m.slackChannelId=:channel AND m.slackTs=:ts")
    int clearDetails(long workspaceId, String teamId, String channel, String ts);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE slack.message SET current_details=NULL WHERE workspace_id=:workspaceId AND slack_team_id=:teamId
        AND jsonb_exists(current_details->'files',:file)
        """, nativeQuery = true)
    int clearFile(long workspaceId, String teamId, String file);

    interface Activity {
        long getThreadId();

        String getLatestTs();

        @Nullable
        Instant getLatestEdit();

        @Nullable
        String getOpening();
    }

    /** Only the admitted opening can label a thread. An omitted turn cannot advance the date. */
    @Query(value = """
        SELECT t.id AS threadId, max(m.slack_ts) AS latestTs, max(m.edited_at) AS latestEdit,
          max(left(m.text, 161)) FILTER (WHERE m.slack_ts=t.slack_thread_ts
            AND m.slack_ts ~ '^[0-9]{10}[.][0-9]{6}$' AND btrim(m.author_slack_user_id)<>'') AS opening
        FROM slack.thread t JOIN slack.message m
          ON m.workspace_id=t.workspace_id AND m.connection_id=t.connection_id AND m.slack_team_id=t.slack_team_id
            AND m.slack_channel_id=t.slack_channel_id AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts
        JOIN slack.channel c ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId AND t.id IN (:threadIds)
        """ + MESSAGE_READ_GUARD + " GROUP BY t.id", nativeQuery = true)
    List<Activity> activity(long workspaceId, long connectionId, String activeTeamId, Collection<Long> threadIds);

    /**
     * Agent-owned {@code ThreadProjection} SPI: the non-tombstoned turns of one thread (root
     * {@code slack_ts = threadTs} + replies {@code slack_thread_ts = threadTs}), oldest first. The caller asks Accounts
     * for the names of the authors. Consent-gated on the SAME read as the message fetch (not only on a prior thread
     * scan): {@code c.consent_state = 'ACTIVE'} is a predicate here, so a channel paused/revoked between enqueue
     * and execution — or on a retry — yields zero rows atomically with the read, never a stale/leaked message.
     * Workspace-pinned.
     *
     * <p>A turn whose author chose No AI comes back without its text: the words stay in the database. One read gives
     * both kinds of turn: with a second read, a message that arrives in between would look like a refused one.
     */
    @Query(
            value = """
                SELECT m.id AS id, m.slack_ts AS slackTs, m.slack_team_id AS slackTeamId,
                  m.author_slack_user_id AS authorSlackUserId, m.author_account_id AS authorAccountId, CASE WHEN NOT
                """ + AUTHOR_CHOSE_NO_AI + """
                  THEN m.text END AS text, m.edited_at AS editedAt
                FROM slack.message m JOIN slack.channel c
                  ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
                WHERE m.workspace_id=:workspaceId AND m.slack_channel_id=:channelId
                  AND (m.slack_thread_ts=:threadTs OR m.slack_ts=:threadTs)
                """ + MESSAGE_VISIBILITY_GUARD + " ORDER BY m.slack_ts",
            nativeQuery = true)
    List<SlackThreadMessageRow> findThreadMessages(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs,
            Pageable pageable);

    @Query(value = """
        SELECT COUNT(*) FROM slack.message m JOIN slack.channel c
          ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE m.workspace_id=:workspaceId AND m.slack_channel_id=:channelId
          AND (m.slack_thread_ts=:threadTs OR m.slack_ts=:threadTs)
        """ + MESSAGE_READ_GUARD, nativeQuery = true)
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
    @Query(value = """
        SELECT COUNT(*) FROM slack.message m JOIN slack.channel c
          ON c.workspace_id=m.workspace_id AND c.slack_channel_id=m.slack_channel_id
        WHERE m.workspace_id=:workspaceId AND m.slack_channel_id=:channelId
          AND (m.slack_thread_ts=:threadTs OR m.slack_ts=:threadTs)
        """ + MESSAGE_VISIBILITY_GUARD, nativeQuery = true)
    long countVisibleTurns(
            @Param("workspaceId") long workspaceId,
            @Param("activeTeamId") String activeTeamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /**
     * Turns of one thread whose earlier words erasure recovery erased ({@link #eraseEditedText}): they have no words
     * until a history read of the channel stores Slack's.
     */
    @Query("SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND"
            + " m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND"
            + " m.deletedAt IS NULL AND m.text IS NULL")
    long countWordlessTurns(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /** Agent-owned {@code ThreadCandidateSource} SPI: count of non-tombstoned turns in one thread, workspace-pinned. */
    @Query("SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND"
            + " m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND"
            + " m.deletedAt IS NULL")
    long countLiveTurns(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs);

    /**
     * Agent-owned {@code ThreadCandidateSource} SPI: count of non-tombstoned turns in one thread whose
     * {@code slack_ts} is strictly greater than {@code watermark} (lexicographic — the same Slack-{@code ts}
     * ordering invariant {@link SlackThreadRepository#upsertOnMessage} relies on), workspace-pinned.
     */
    @Query("SELECT COUNT(m) FROM SlackMessage m WHERE m.workspaceId = :workspaceId AND m.slackTeamId = :teamId AND"
            + " m.slackChannelId = :channelId AND (m.slackThreadTs = :threadTs OR m.slackTs = :threadTs) AND"
            + " m.deletedAt IS NULL AND m.slackTs > :watermark")
    long countLiveTurnsSince(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("channelId") String channelId,
            @Param("threadTs") String threadTs,
            @Param("watermark") String watermark);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Verified account absorption moves its author references across every workspace")
    @Query(
            value = "UPDATE slack.message SET author_account_id=:claimed WHERE author_account_id=:unclaimed",
            nativeQuery = true)
    int absorbAuthorAccount(@Param("claimed") long claimedAccountId, @Param("unclaimed") long unclaimedAccountId);

    @WorkspaceAgnostic("Account absorption verifies source references before removing source memberships")
    boolean existsByAuthorAccountId(Long accountId);

    /** Bound the version check before loading text in the same read snapshot. */
    @Query(value = """
        SELECT count(*) BETWEEN 1 AND 100 AND sum(bytes) <= 131072 AND count(bytes) = count(*)
        FROM (
          SELECT octet_length(m.text) AS bytes FROM slack.message m
          WHERE m.workspace_id=:workspaceId AND m.slack_team_id=:teamId AND m.slack_channel_id=:channelId
            AND (m.slack_thread_ts=:threadTs OR m.slack_ts=:threadTs) AND m.deleted_at IS NULL
          LIMIT 101
        ) windowed
        """, nativeQuery = true)
    boolean fitsEvidenceWindow(long workspaceId, String teamId, String channelId, String threadTs);
}
