package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Scoped access to Slack thread aggregates. Every finder carries the {@code workspace_id} predicate the tenancy
 * {@code StatementInspector} requires.
 */
@Transactional(readOnly = true)
public interface SlackThreadRepository extends JpaRepository<SlackThread, Long>, SlackThreadMessages {
    Optional<SlackThread> findByWorkspaceIdAndId(Long workspaceId, Long id);

    Optional<SlackThread> findByWorkspaceIdAndSlackTeamIdAndSlackChannelIdAndSlackThreadTs(
            Long workspaceId, String teamId, String slackChannelId, String slackThreadTs);

    @Query(
            "SELECT t.id FROM SlackThread t WHERE t.workspaceId=:workspaceId AND t.connectionId=:connectionId AND t.itemId=:itemId")
    Optional<Long> threadId(long workspaceId, long connectionId, long itemId);

    default @Nullable Long threadId(ItemRef item) {
        var connection = item.connectionId();
        return connection == null || !ThreadEvents.THREAD.equals(item.kind())
                ? null
                : threadId(item.workspaceId(), connection, item.itemId()).orElse(null);
    }

    interface ThreadOfItem {
        long getItemId();

        long getConnectionId();

        long getThreadId();
    }

    @Query("SELECT t.itemId AS itemId, t.connectionId AS connectionId, t.id AS threadId FROM SlackThread t"
            + " WHERE t.workspaceId=:workspaceId AND t.connectionId IN :connectionIds AND t.itemId IN :itemIds")
    List<ThreadOfItem> threadsOfItems(long workspaceId, Collection<Long> connectionIds, Collection<Long> itemIds);

    /** {@link #threadId(ItemRef)} for the items of one page. An item without a thread is absent. */
    default Map<ItemRef, Long> threadIds(long workspaceId, Collection<ItemRef> items) {
        var selected = items.stream()
                .filter(item -> item.workspaceId() == workspaceId
                        && item.connectionId() != null
                        && ThreadEvents.THREAD.equals(item.kind()))
                .collect(Collectors.toSet());
        if (selected.isEmpty()) return Map.of();
        var stored = threadsOfItems(
                workspaceId,
                selected.stream().map(ItemRef::connectionId).collect(Collectors.toSet()),
                selected.stream().map(ItemRef::itemId).collect(Collectors.toSet()));
        var ids = new HashMap<ItemRef, Long>();
        for (var item : selected)
            for (var thread : stored)
                if (thread.getItemId() == item.itemId()
                        && Objects.equals(item.connectionId(), thread.getConnectionId()))
                    ids.put(item, thread.getThreadId());
        return ids;
    }

    /** Collect the threads for erasure before removing their selected items. */
    @Query("SELECT t.id FROM SlackThread t WHERE t.workspaceId = :workspaceId AND t.slackChannelId = :slackChannelId")
    List<Long> findIdsByWorkspaceIdAndSlackChannelId(
            @Param("workspaceId") Long workspaceId, @Param("slackChannelId") String slackChannelId);

    /** Every thread of one workspace, for the erasure of its Slack data. */
    @Query("SELECT t.id FROM SlackThread t WHERE t.workspaceId = :workspaceId")
    List<Long> findIdsByWorkspaceId(@Param("workspaceId") Long workspaceId);

    @Query("SELECT COUNT(t)>0 FROM SlackThread t WHERE t.workspaceId=:workspaceId AND"
            + " COALESCE(t.lastTs,t.slackThreadTs)<:cutoffTs")
    boolean hasAgedThreads(Long workspaceId, String cutoffTs);

    /**
     * Retention sweep: the ids of every thread aggregate for a workspace that has gone cold — its most recent
     * activity ({@code last_ts}, the newest message in the thread) is strictly older than {@code cutoffTs}.
     * Because {@code last_ts} is the maximum message {@code ts} in the thread, "last_ts older than the cutoff" is
     * exactly "every message in the thread is older than the cutoff", so the whole thread (raw messages, the
     * {@code participant_account_ids} aggregate, and the derived CONVERSATION feedback) can be erased together.
     *
     * <p>{@code cutoffTs} is the retention cutoff rendered as a Slack {@code ts} string
     * ({@code <10-digit-epoch-seconds>.000000}); the comparison is lexicographic, which equals numeric ordering for
     * the fixed {@code <10-digit>.<6-digit>} Slack {@code ts} format (the same invariant {@link #upsertOnMessage}
     * relies on).
     */
    @Query("SELECT t.id FROM SlackThread t WHERE t.workspaceId = :workspaceId AND COALESCE(t.lastTs,t.slackThreadTs) <"
            + " :cutoffTs")
    List<Long> findAgedThreadIds(@Param("workspaceId") Long workspaceId, @Param("cutoffTs") String cutoffTs);

    @Query("SELECT t.itemId FROM SlackThread t WHERE t.workspaceId=:workspaceId AND t.id=:threadId")
    Optional<Long> itemId(long workspaceId, long threadId);

    interface Place {
        long getItemId();

        long getConnectionId();

        long getId();

        String getSlackTeamId();

        String getSlackChannelId();

        String getSlackThreadTs();
    }

    /** Where Slack has these threads. The ids are one array, as in {@link #deleteByIds}. */
    @NativeQuery("SELECT id, item_id, connection_id, slack_team_id, slack_channel_id, slack_thread_ts FROM slack.thread"
            + " WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[])) ORDER BY connection_id,item_id")
    List<Place> findPlaces(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    /**
     * Deletes these threads of a workspace. Only {@code SlackThreadRemoval} calls it, which also ends their items. The ids
     * are one array: a workspace can hold more threads than a statement takes parameters.
     */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM slack.thread WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS bigint[]))",
            nativeQuery = true)
    int deleteByIds(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    /**
     * Person erasure (opt-out / account hard-delete): drop one member's id out of every thread's
     * {@code participant_account_ids} for a workspace via {@code array_remove}. The append-only participant array
     * otherwise keeps a person's id (and, on id reuse, their thread visibility) after they leave — this prunes it.
     * The {@code :memberId = ANY(participant_account_ids)} guard narrows the write set to rows that actually contain
     * the member (GIN-indexed), so unaffected threads are not rewritten. Idempotent.
     *
     * @return the number of thread aggregates pruned
     */
    @Modifying
    @Transactional
    @Query(
            value =
                    "UPDATE slack.thread SET has_unstored_reply = NULL, own_messages = CAST('[]' AS jsonb), participant_account_ids ="
                            + " array_remove(participant_account_ids, :memberId) WHERE workspace_id = :workspaceId AND slack_team_id=:teamId AND :memberId ="
                            + " ANY(participant_account_ids)",
            nativeQuery = true)
    int pruneParticipant(
            @Param("workspaceId") long workspaceId, @Param("teamId") String teamId, @Param("memberId") long memberId);

    /** Lock first so a concurrent insert either counts here or increments this result after the lock. */
    @Query(value = """
        SELECT t.id FROM slack.thread t JOIN slack.message m
          ON m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND m.slack_team_id=t.slack_team_id
            AND m.slack_channel_id=t.slack_channel_id AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts
        WHERE t.workspace_id=:workspaceId AND m.id=:messageId FOR UPDATE OF t
        """, nativeQuery = true)
    Optional<Long> lockForMessage(long workspaceId, long messageId);

    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET (has_unstored_reply,first_ts,last_ts,message_count,participant_account_ids) = (
            SELECT CAST(NULL AS boolean),min(m.slack_ts),max(m.slack_ts),count(*),
                coalesce(array_agg(DISTINCT m.author_account_id ORDER BY m.author_account_id)
                    FILTER (WHERE m.author_account_id IS NOT NULL),'{}'::bigint[])
            FROM slack.message m WHERE m.workspace_id=:workspaceId AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND m.slack_team_id=t.slack_team_id
              AND m.slack_channel_id=t.slack_channel_id AND coalesce(m.slack_thread_ts,m.slack_ts)=t.slack_thread_ts
              AND m.deleted_at IS NULL)
        WHERE t.workspace_id=:workspaceId AND t.id=:threadId
        """, nativeQuery = true)
    int recount(long workspaceId, long threadId);

    /** A reply that is not stored came. The thread keeps neither its author nor its time. */
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread SET has_unstored_reply=true
        WHERE workspace_id=:workspaceId AND slack_team_id=:teamId AND slack_channel_id=:channelId
          AND slack_thread_ts=:root AND has_unstored_reply IS DISTINCT FROM true
        """, nativeQuery = true)
    int markUnstoredReply(long workspaceId, String teamId, String channelId, String root);

    /**
     * Compares the stored replies with the number that Slack gave. A reply that was refused after Slack answered stays
     * known.
     */
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET has_unstored_reply=coalesce(t.has_unstored_reply,false) OR :replies > (
            SELECT count(*) FROM slack.message m
            WHERE m.workspace_id=:workspaceId AND m.connection_id IS NOT DISTINCT FROM t.connection_id
              AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
              AND m.slack_thread_ts=t.slack_thread_ts AND m.slack_ts<>t.slack_thread_ts AND m.deleted_at IS NULL)
        WHERE t.workspace_id=:workspaceId AND t.slack_team_id=:teamId AND t.slack_channel_id=:channelId
          AND t.slack_thread_ts=:root
        """, nativeQuery = true)
    int compareReplies(long workspaceId, String teamId, String channelId, String root, int replies);

    /** Whether Slack is known to have a reply that is not stored. */
    @Query("SELECT COUNT(t) > 0 FROM SlackThread t WHERE t.workspaceId = :workspaceId AND t.id = :threadId"
            + " AND t.hasUnstoredReply = true")
    boolean missesAReply(long workspaceId, long threadId);

    /**
     * Keeps what Hephaestus wrote, so that its other conversations know it. Not in a channel that stopped, and not if
     * somebody already deleted the message. Kept once, also when the send is found again.
     *
     * @param root the thread that holds the message, which is the message itself outside a thread
     * @param top whether everybody in the channel sees it without opening a thread
     */
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET own_messages=t.own_messages || jsonb_build_array(jsonb_build_object(
            'ts',CAST(:ts AS text),'root',CAST(:root AS text),'top',CAST(:top AS boolean),'text',CAST(:text AS text)))
        WHERE t.workspace_id=:workspaceId AND t.connection_id=:connectionId AND t.item_id=:item
          AND NOT t.own_messages @> jsonb_build_array(jsonb_build_object('ts',CAST(:ts AS text)))
          AND EXISTS (SELECT 1 FROM slack.channel c WHERE c.workspace_id=:workspaceId
              AND c.slack_channel_id=t.slack_channel_id AND c.consent_state='ACTIVE')
          AND NOT EXISTS (SELECT 1 FROM slack.message m WHERE m.workspace_id=:workspaceId
              AND m.slack_team_id=t.slack_team_id AND m.slack_channel_id=t.slack_channel_id
              AND m.slack_ts=:ts AND m.deleted_at IS NOT NULL)
        """, nativeQuery = true)
    int keepOwn(long workspaceId, long connectionId, long item, String ts, String root, boolean top, String text);

    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET own_messages=(
            SELECT jsonb_agg(CASE WHEN o.said->>'ts'=:ts
                THEN o.said || jsonb_build_object('text',CAST(:text AS text)) ELSE o.said END ORDER BY o.place)
            FROM jsonb_array_elements(t.own_messages) WITH ORDINALITY AS o(said,place))
        WHERE t.workspace_id=:workspaceId AND t.slack_team_id=:teamId AND t.slack_channel_id=:channelId
          AND t.own_messages @> jsonb_build_array(jsonb_build_object('ts',CAST(:ts AS text)))
        """, nativeQuery = true)
    int correctOwn(long workspaceId, String teamId, String channelId, String ts, String text);

    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET own_messages=coalesce((
            SELECT jsonb_agg(o.said ORDER BY o.place)
            FROM jsonb_array_elements(t.own_messages) WITH ORDINALITY AS o(said,place)
            WHERE o.said->>'ts'<>:ts),CAST('[]' AS jsonb))
        WHERE t.workspace_id=:workspaceId AND t.slack_team_id=:teamId AND t.slack_channel_id=:channelId
          AND t.own_messages @> jsonb_build_array(jsonb_build_object('ts',CAST(:ts AS text)))
        """, nativeQuery = true)
    int forgetOwn(long workspaceId, String teamId, String channelId, String ts);

    /** Before the messages of a person are deleted: their replies stay in Slack. An answer can repeat their words. */
    @Modifying
    @Transactional
    @Query(value = """
        UPDATE slack.thread t SET has_unstored_reply=NULL,own_messages=CAST('[]' AS jsonb)
        WHERE t.workspace_id=:workspaceId AND t.slack_team_id=:teamId AND t.slack_thread_ts IN (
            SELECT coalesce(m.slack_thread_ts,m.slack_ts) FROM slack.message m
            WHERE m.workspace_id=:workspaceId AND m.slack_team_id=:teamId AND m.author_slack_user_id=:slackUserId
              AND m.slack_channel_id=t.slack_channel_id)
        """, nativeQuery = true)
    int forgetReplies(long workspaceId, String teamId, String slackUserId);

    /** Scoped row count for a workspace. */
    long countByWorkspaceId(Long workspaceId);

    /**
     * Deliberately unscoped: the scheduler scans settled threads across workspaces, and every result carries its
     * workspace id.
     */
    @Query("""
        SELECT t.workspaceId AS workspaceId,
               t.id AS threadId,
               c.connectionId AS connectionId,
               c.consentAnnouncementId AS consentId,
               c.ingestAfter AS ingestAfter,
               c.readersNoticeAt AS readersNoticeAt,
               t.slackChannelId AS slackChannelId,
               c.slackTeamId AS slackTeamId,
               c.channelName AS slackChannelName,
               t.slackThreadTs AS slackThreadTs,
               t.lastTs AS lastTs,
               t.lastReviewedTs AS lastReviewedTs,
               t.participantAccountIds AS participantAccountIds
        FROM SlackThread t
        JOIN SlackMonitoredChannel c ON c.workspaceId = t.workspaceId AND c.connectionId = t.connectionId AND c.slackTeamId = t.slackTeamId AND c.slackChannelId = t.slackChannelId
        WHERE c.consentState = de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE
          AND t.lastTs IS NOT NULL
          AND (t.lastReviewedTs IS NULL OR t.lastTs > t.lastReviewedTs)
          AND t.messageCount >= :minMessageCount
        ORDER BY t.lastTs ASC
        """)
    List<SettledCandidateRow> findSettledCandidateRows(@Param("minMessageCount") int minMessageCount);

    /**
     * Selected threads by id, carrying the same consent condition the sweep applies.
     *
     * <p>Workspace-pinned, and the {@code ACTIVE} join is not optional: this is the lookup the pending-
     * signal reaper uses days after the fact, and a channel whose consent was withdrawn in the meantime
     * must stop producing reviews immediately rather than at the next sweep.
     */
    String CONSENTED_THREADS = """
        SELECT t.workspaceId AS workspaceId,
               t.id AS threadId,
               c.connectionId AS connectionId,
               c.consentAnnouncementId AS consentId,
               c.ingestAfter AS ingestAfter,
               c.readersNoticeAt AS readersNoticeAt,
               t.slackChannelId AS slackChannelId,
               c.slackTeamId AS slackTeamId,
               c.channelName AS slackChannelName,
               t.slackThreadTs AS slackThreadTs,
               t.lastTs AS lastTs,
               t.lastReviewedTs AS lastReviewedTs,
               t.participantAccountIds AS participantAccountIds
        FROM SlackThread t
        JOIN SlackMonitoredChannel c ON c.workspaceId = t.workspaceId AND c.connectionId = t.connectionId AND c.slackTeamId = t.slackTeamId AND c.slackChannelId = t.slackChannelId
        WHERE c.consentState = de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE
          AND t.workspaceId = :workspaceId
          AND t.lastTs IS NOT NULL
        """;

    @Query(CONSENTED_THREADS + " AND t.id = :threadId")
    Optional<SettledCandidateRow> findConsentedCandidateRow(
            @Param("workspaceId") long workspaceId, @Param("threadId") long threadId);

    @Query(CONSENTED_THREADS + " AND t.id IN :threadIds")
    List<SettledCandidateRow> findConsentedCandidates(
            @Param("workspaceId") long workspaceId, @Param("threadIds") Collection<Long> threadIds);

    @Query("""
        SELECT COUNT(t) > 0 FROM SlackThread t
        JOIN SlackMonitoredChannel c ON c.workspaceId = t.workspaceId AND c.connectionId = t.connectionId AND c.slackTeamId = t.slackTeamId AND c.slackChannelId = t.slackChannelId
        WHERE t.workspaceId = :workspaceId AND t.id = :threadId
          AND c.consentState = de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.PAUSED
        """)
    boolean isPaused(long workspaceId, long threadId);

    interface SettledCandidateRow {
        long getWorkspaceId();

        long getThreadId();

        @Nullable
        UUID getConsentId();

        @Nullable
        Instant getIngestAfter();

        @Nullable
        Instant getReadersNoticeAt();

        @Nullable
        Long getConnectionId();

        String getSlackChannelId();

        String getSlackTeamId();

        @Nullable
        String getSlackChannelName();

        String getSlackThreadTs();

        String getLastTs();

        @Nullable
        String getLastReviewedTs();

        long[] getParticipantAccountIds();
    }

    /**
     * Agent-owned {@code ThreadProjection} SPI (participant-firewalled thread listing): threads in the
     * workspace whose channel consent is {@code ACTIVE} and whose participant set contains {@code audienceAccountId},
     * newest-active first, capped at {@code limit}. Native — Postgres {@code = ANY(participant_account_ids)} GIN
     * array-membership has no portable JPQL form. Columns: {@code slack_channel_id}, {@code channel_name}
     * (nullable), {@code slack_thread_ts}, {@code message_count}, {@code id} — unpacked by the caller into its own row type.
     */
    @Query(value = """
        SELECT t.slack_channel_id, c.channel_name, t.slack_thread_ts, t.message_count, t.id
        FROM slack.thread t
        JOIN slack.channel c ON c.workspace_id = t.workspace_id AND c.connection_id=t.connection_id AND c.slack_team_id = t.slack_team_id AND c.slack_channel_id = t.slack_channel_id
        WHERE t.workspace_id = :workspaceId
          AND c.consent_state = 'ACTIVE'
          AND c.connection_id=:connectionId AND c.slack_team_id = :teamId
          AND :audienceAccountId = ANY(t.participant_account_ids)
        ORDER BY t.last_ts DESC NULLS LAST
        LIMIT :limit
        """, nativeQuery = true)
    List<Object[]> findParticipatingThreadRows(
            @Param("workspaceId") long workspaceId,
            @Param("connectionId") long connectionId,
            @Param("teamId") String teamId,
            @Param("audienceAccountId") long audienceAccountId,
            @Param("limit") int limit);

    /** Advances the completed-review watermark without allowing late reviews to rewind it. */
    @Modifying
    @Transactional
    @Query("UPDATE SlackThread t SET t.lastReviewedTs = :lastTs WHERE t.workspaceId = :workspaceId AND t.id ="
            + " :threadId AND (t.lastReviewedTs IS NULL OR t.lastReviewedTs < :lastTs)")
    int advanceReviewWatermark(
            @Param("workspaceId") long workspaceId, @Param("threadId") long threadId, @Param("lastTs") String lastTs);

    interface PersonSourceIdentityRow {
        long getServerId();

        String getSubject();

        String getTeamId();
    }

    @WorkspaceAgnostic("Instance-admin person selection pins an exact provider and native identity across workspaces")
    @Query(value = """
        SELECT DISTINCT t.id
                FROM slack.message m JOIN slack.thread t ON t.workspace_id=m.workspace_id AND t.connection_id IS NOT DISTINCT FROM m.connection_id AND t.slack_team_id=m.slack_team_id
                    AND t.slack_channel_id=m.slack_channel_id
                    AND t.slack_thread_ts=COALESCE(m.slack_thread_ts,m.slack_ts)
                JOIN item_connection selected ON selected.workspace_id=t.workspace_id
                    AND selected.connection_id=t.connection_id AND selected.item_id=t.item_id
                JOIN integration_server_view p ON p.id=selected.server_id AND p.type='SLACK' AND p.server_url='https://slack.com'
                 WHERE p.id=:serverId AND m.author_slack_user_id=:subject AND m.slack_team_id=:teamId
        """, nativeQuery = true)
    List<Long> findPersonSourceIds(
            @Param("serverId") long serverId, @Param("subject") String subject, @Param("teamId") String teamId);

    @Query(value = """
        SELECT DISTINCT p.id AS serverId,m.author_slack_user_id AS subject,m.slack_team_id AS teamId
                FROM slack.message m JOIN slack.thread t ON t.workspace_id=m.workspace_id AND t.connection_id IS NOT DISTINCT FROM m.connection_id AND t.slack_team_id=m.slack_team_id
                    AND t.slack_channel_id=m.slack_channel_id
                    AND t.slack_thread_ts=COALESCE(m.slack_thread_ts,m.slack_ts)
                JOIN item_connection selected ON selected.workspace_id=t.workspace_id
                    AND selected.connection_id=t.connection_id AND selected.item_id=t.item_id
                JOIN integration_server_view p ON p.id=selected.server_id AND p.type='SLACK' AND p.server_url='https://slack.com'
                 WHERE t.workspace_id=:workspaceId AND t.item_id=:threadId AND m.author_slack_user_id IS NOT NULL AND m.author_slack_user_id<>''
        """, nativeQuery = true)
    List<PersonSourceIdentityRow> findPersonSourceIdentities(
            @Param("workspaceId") long workspaceId, @Param("threadId") long threadId);

    @Modifying
    @Transactional
    @WorkspaceAgnostic("Verified account absorption moves and deduplicates participants across every workspace")
    @Query(value = """
        UPDATE slack.thread SET participant_account_ids=ARRAY(
            SELECT DISTINCT CASE WHEN account_id=:unclaimed THEN :claimed ELSE account_id END
            FROM unnest(participant_account_ids) account_id ORDER BY 1)
        WHERE :unclaimed=ANY(participant_account_ids)
        """, nativeQuery = true)
    int absorbParticipantAccount(@Param("claimed") long claimedAccountId, @Param("unclaimed") long unclaimedAccountId);

    @WorkspaceAgnostic("Account absorption verifies source references before removing source memberships")
    @Query(
            value = "SELECT EXISTS(SELECT 1 FROM slack.thread WHERE :accountId=ANY(participant_account_ids))",
            nativeQuery = true)
    boolean containsAccount(@Param("accountId") long accountId);

    @WorkspaceAgnostic("Erasure of a person finds the workspaces of the threads that the person wrote in")
    @Query(value = """
        SELECT DISTINCT t.workspace_id FROM slack.thread t WHERE t.id = ANY(CAST(:ids AS bigint[]))
        """, nativeQuery = true)
    Set<Long> findWorkspacesOf(@Param("ids") Long[] ids);

    /** The threads that still hold as many messages as were ever stored in them. */
    @Query(value = """
        SELECT t.id FROM slack.thread t
        WHERE t.workspace_id = :workspaceId AND t.id = ANY(CAST(:ids AS bigint[])) AND t.message_count <= (
            SELECT count(*) FROM slack.message m
            WHERE m.workspace_id = t.workspace_id AND m.slack_channel_id = t.slack_channel_id
              AND COALESCE(m.slack_thread_ts, m.slack_ts) = t.slack_thread_ts AND m.deleted_at IS NULL)
        """, nativeQuery = true)
    Set<Long> findComplete(@Param("workspaceId") long workspaceId, @Param("ids") Long[] ids);

    /** Whether a backfill may have left messages of the thread that started at {@code threadTs} unread. */
    @Query("SELECT COUNT(c) > 0 FROM SlackMonitoredChannel c WHERE c.workspaceId = :workspaceId "
            + "AND c.slackTeamId = :teamId AND c.slackChannelId = :slackChannelId AND c.historyGapTs >= :threadTs")
    boolean isAtOrBeforeHistoryGap(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") String teamId,
            @Param("slackChannelId") String slackChannelId,
            @Param("threadTs") String threadTs);

    @Query("""
        SELECT t.id AS id, c.channelName AS name, c.connectionId AS connectionId FROM SlackThread t
        LEFT JOIN SlackMonitoredChannel c ON c.workspaceId=t.workspaceId AND c.connectionId=t.connectionId AND c.slackTeamId=t.slackTeamId AND c.slackChannelId=t.slackChannelId
          AND c.consentState=de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState.ACTIVE
          AND t.lastTs IS NOT NULL
        WHERE t.workspaceId=:workspaceId AND t.id IN :ids
        """)
    List<ThreadLabel> labels(long workspaceId, Collection<Long> ids);

    interface ThreadLabel {
        @Nullable
        Long getConnectionId();

        long getId();

        @Nullable
        String getName();
    }

    /** Threads of admitted channels without a turn that must stay hidden. It says nothing about who may read them. */
    String WHOLE_THREADS = """
        SELECT t.id
        FROM slack.thread t JOIN slack.channel c ON c.workspace_id=t.workspace_id AND c.connection_id=t.connection_id AND c.slack_team_id=t.slack_team_id
            AND c.slack_channel_id=t.slack_channel_id
        WHERE t.workspace_id=:workspaceId AND t.id IN (:ids)
            AND c.slack_team_id=:activeTeamId AND c.connection_id=:connectionId AND c.consent_state='ACTIVE'
            AND NOT EXISTS (SELECT 1 FROM slack.message turn WHERE turn.workspace_id=t.workspace_id AND turn.connection_id=t.connection_id AND turn.slack_team_id=t.slack_team_id
                AND turn.slack_channel_id=t.slack_channel_id AND turn.deleted_at IS NULL
                AND (turn.slack_thread_ts=t.slack_thread_ts OR turn.slack_ts=t.slack_thread_ts)
                AND NOT EXISTS (SELECT 1 FROM slack.message m WHERE m.id=turn.id
        """ + SlackMessageRepository.MESSAGE_VISIBILITY_GUARD + "))";

    /** For a reader whom {@code ChannelReaders} admitted to the channel in the same transaction. */
    @Query(value = WHOLE_THREADS, nativeQuery = true)
    List<Long> whole(long workspaceId, long connectionId, String activeTeamId, Collection<Long> ids);

    /**
     * Without an answer from Slack: only a thread that the person wrote in, for a label without channel, title or
     * address.
     */
    @Query(value = WHOLE_THREADS + """
            AND :accountId = ANY(t.participant_account_ids)
            AND EXISTS (SELECT 1 FROM slack.message m WHERE m.workspace_id=t.workspace_id AND m.connection_id IS NOT DISTINCT FROM t.connection_id AND m.slack_team_id=t.slack_team_id
                AND m.slack_channel_id=t.slack_channel_id AND m.deleted_at IS NULL
                AND (m.slack_thread_ts=t.slack_thread_ts OR m.slack_ts=t.slack_thread_ts)
                AND m.author_account_id=:accountId)
        """, nativeQuery = true)
    List<Long> references(
            long workspaceId, long connectionId, long accountId, String activeTeamId, Collection<Long> ids);
}
