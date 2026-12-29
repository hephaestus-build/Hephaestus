package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DueWorkKind;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ConversationEntryRepository extends JpaRepository<ConversationEntry, UUID> {

    @Query("SELECT e.accountId FROM ConversationEntry e WHERE e.id = :id AND e.workspaceId = :workspaceId")
    Optional<Long> findAccountIdByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** One entry without its payload: what the context path orders, selects and marks. */
    interface Head {
        UUID getId();

        UUID getConversationId();

        Long getSeq();

        String getKind();

        String getSurface();

        @Nullable
        UUID getTurnId();

        /** The stored Pi entry's id, or {@code null} when Pi never wrote the entry. */
        @Nullable
        String getPiId();

        @Nullable
        String getFirstKept();

        /** Redacted without a Pi skeleton ({@link ConversationRedaction}), or {@link #UNPROVEN}. */
        Boolean getOmitted();
    }

    interface EntryRef {
        UUID getId();

        Long getWorkspaceId();

        UUID getConversationId();

        long getAccountId();

        String getKind();

        @Nullable
        UUID getTurnId();

        boolean getRedactionPending();
    }

    /** How many messages a conversation holds after a sequence number, and when the newest was written. */
    interface MessageSpan {
        long getCount();

        @Nullable
        Instant getNewest();
    }

    /**
     * A developer's delete of their whole conversation hides the entry {@code e}: it was erased at or before the marker
     * of its tree ({@link Conversation#getClearedThrough}), and no thread under it keeps words. An entry that is not
     * erased is never hidden, and neither is one erased later, whatever its age: an absorbed account brings older
     * entries. The database stamps the erasure and the marker, so the clocks of the replicas do not matter.
     */
    String CLEARED = """
            (e.redacted_at IS NOT NULL
             AND e.redacted_at <= COALESCE((SELECT m.cleared_through FROM conversation c0
                 JOIN conversation m ON m.id = COALESCE(c0.parent_conversation_id, c0.id)
                 WHERE c0.id = e.conversation_id), CAST('-infinity' AS timestamptz))
             AND NOT EXISTS (SELECT 1 FROM conversation below
                 JOIN conversation_entry reply ON reply.conversation_id = below.id
                     AND reply.workspace_id = below.workspace_id
                 WHERE below.parent_entry_id = e.id AND below.workspace_id = e.workspace_id
                   AND reply.redacted_at IS NULL))
            """;

    /** The system wrote nothing for the reader when the run failed or stopped. */
    String UNPUBLISHED = """
            EXISTS (SELECT 1 FROM conversation_turn t
                 WHERE (t.id,t.workspace_id)=(e.turn_id,e.workspace_id)
                   AND t.surface='SYSTEM' AND t.status<>'DONE')
            """;

    /**
     * The entries the app can show, as a predicate on {@code e}: the developer's messages, deleted
     * ones included, and Hephaestus's messages that have text or call a link tool ({@code link_result}, {@code link_problem},
     * {@code show_feedback}). Tool results, summaries, system entries and erased answers stay out unless a system message has surviving replies. A Hephaestus message
     * without text whose calls show nothing matches, but the app does not show it ({@code ConversationEntryViews.shows}).
     * The placeholders that a delete of the whole conversation hides stay out too ({@link #CLEARED}).
     */
    String SHOWN = """
             e.kind IN ('USER', 'ANSWER')
             AND NOT\s""" + CLEARED + """
             AND NOT\s""" + UNPUBLISHED + """
             AND (e.kind <> 'ANSWER' OR (e.surface = 'SYSTEM' AND e.redacted_at IS NOT NULL AND EXISTS (
                 SELECT 1 FROM conversation child JOIN conversation_entry reply
                    ON (reply.workspace_id, reply.conversation_id) = (child.workspace_id, child.id)
                 WHERE child.workspace_id = e.workspace_id AND child.parent_entry_id = e.id
                   AND reply.redacted_at IS NULL AND reply.kind IN ('USER', 'ANSWER')))
               OR (e.redacted_at IS NULL AND (e.text <> '' OR EXISTS (
                 SELECT 1 FROM jsonb_array_elements(CASE WHEN jsonb_typeof(e.payload -> 'message' -> 'content') = 'array'
                     THEN e.payload -> 'message' -> 'content' ELSE '[]'::jsonb END) AS block(value)
                 WHERE block.value ->> 'type' = 'toolCall'
                   AND block.value ->> 'name' IN ('link_result', 'link_problem', 'show_feedback')))))
            """;

    /**
     * An entry, as a predicate on {@code e}, that a turn's attempt wrote before attempts recorded their basis
     * ({@link ConversationBasis}). Its sources are unknown, so a removal cannot find it. It stays the owner's app history:
     * the app shows it and the owner's export holds it. Hephaestus's context, its search and its compaction never read it.
     */
    String UNPROVEN = "(e.kind IN ('ANSWER', 'TOOL_RESULT', 'SUMMARY', 'SYSTEM') AND e.basis_id IS NULL)";

    /** A thread on a message: how many messages the app shows in it, and the newest one. */
    interface ThreadSummary {
        UUID getConversationId();

        UUID getParentEntryId();

        long getReplies();

        @Nullable
        Instant getLastReplyAt();

        /** {@code 0} for a thread that shows no message yet. */
        long getLatestSeq();
    }

    Optional<ConversationEntry> findByIdAndWorkspaceId(UUID id, Long workspaceId);

    /** The same visibility predicate for a live entry as for a page or search. */
    @Query(
            value =
                    "SELECT EXISTS(SELECT 1 FROM conversation_entry e WHERE e.workspace_id=:workspaceId AND e.id=:id AND "
                            + SHOWN + ")",
            nativeQuery = true)
    boolean isShown(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    /** The conversation an entry belongs to, read without loading the entry. */
    @Query("SELECT e.conversationId FROM ConversationEntry e WHERE e.id = :id AND e.workspaceId = :workspaceId")
    Optional<UUID> findConversationIdByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") Long workspaceId);

    /** A page of the entries the app shows, newest first, before a sequence number. */
    @Query(value = """
            SELECT e.* FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.conversation_id = :conversationId AND e.seq < :beforeSeq AND
            """ + SHOWN + """
            ORDER BY e.seq DESC
            LIMIT :limit
            """, nativeQuery = true)
    List<ConversationEntry> findShownBefore(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("beforeSeq") long beforeSeq,
            @Param("limit") int limit);

    /** The sequence number of the newest entry the app shows, {@code 0} when it shows none. */
    @Query(value = """
            SELECT COALESCE(MAX(e.seq), 0) FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.conversation_id = :conversationId AND
            """ + SHOWN, nativeQuery = true)
    long findLatestShownSeq(@Param("workspaceId") Long workspaceId, @Param("conversationId") UUID conversationId);

    /**
     * When Hephaestus's newest shown answer in the main conversation or any of its threads was written, or {@code null}: the
     * watermark a client compares with what it has seen. A redacted answer is not shown, so it does not count.
     */
    @Query(value = """
            SELECT MAX(e.created_at) FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId
              AND e.conversation_id IN (
                  SELECT c.id FROM conversation c
                  WHERE c.workspace_id = :workspaceId
                    AND (c.id = :mainId OR c.parent_conversation_id = :mainId))
              AND e.kind = 'ANSWER' AND e.redacted_at IS NULL AND NOT (e.surface = 'SYSTEM' AND e.turn_id IS NULL)
              AND
            """ + SHOWN, nativeQuery = true)
    @Nullable
    Instant findLatestAnswerAt(@Param("workspaceId") Long workspaceId, @Param("mainId") UUID mainId);

    /** {@link ThreadSummary} columns over the threads {@code c}, grouped by thread. */
    String THREAD_SUMMARIES = """
            SELECT c.id AS "conversationId", c.parent_entry_id AS "parentEntryId", COUNT(e.id) AS "replies",
                   MAX(e.created_at) AS "lastReplyAt", COALESCE(MAX(e.seq), 0) AS "latestSeq"
            FROM conversation c
            LEFT JOIN conversation_entry e ON e.conversation_id = c.id AND e.workspace_id = c.workspace_id AND
            """ + SHOWN;

    @Query(value = THREAD_SUMMARIES + """
            WHERE c.workspace_id = :workspaceId AND c.parent_entry_id IN (:parentEntryIds)
            GROUP BY c.id, c.parent_entry_id
            """, nativeQuery = true)
    List<ThreadSummary> findThreadSummaries(
            @Param("workspaceId") Long workspaceId, @Param("parentEntryIds") Collection<UUID> parentEntryIds);

    /**
     * The threads of a main conversation with their replies on these surfaces. With {@code everySurface}, every thread
     * that the app can still show is listed, latest activity first: a thread with no entry yet is listed, and a thread
     * whose entries the app all hides, as after a delete of the whole conversation, is left out. Without it, a thread
     * with no such reply is left out and the order follows the newest such reply: activity on another surface leaves no
     * trace (ADR 0123 decision 4).
     */
    @Query(value = THREAD_SUMMARIES + """
              AND e.surface IN (:surfaces)
            WHERE c.workspace_id = :workspaceId AND c.parent_conversation_id = :mainId
            GROUP BY c.id, c.parent_entry_id, c.last_activity_at
            HAVING COUNT(e.id) > 0 OR (CAST(:everySurface AS boolean) AND NOT EXISTS (
                SELECT 1 FROM conversation_entry x WHERE x.conversation_id = c.id AND x.workspace_id = c.workspace_id))
            ORDER BY CASE WHEN CAST(:everySurface AS boolean) THEN c.last_activity_at ELSE MAX(e.created_at) END DESC,
                c.id
            LIMIT :limit
            """, nativeQuery = true)
    List<ThreadSummary> findThreadSummariesOfMain(
            @Param("workspaceId") Long workspaceId,
            @Param("mainId") UUID mainId,
            @Param("surfaces") Collection<String> surfaces,
            @Param("everySurface") boolean everySurface,
            @Param("limit") int limit);

    /**
     * The tool results, as a predicate on {@code r}, of the link tool calls that succeeded. The app shows a link call
     * only when its result is not an error. A result names its call by {@code toolCallId}.
     */
    String SUCCEEDED_LINK_RESULT = """
             r.kind = 'TOOL_RESULT' AND r.redacted_at IS NULL
             AND r.payload -> 'message' ->> 'toolName' IN ('link_result', 'link_problem', 'show_feedback')
             AND COALESCE(r.payload -> 'message' ->> 'isError', 'false') <> 'true'
            """;

    /**
     * The link tool calls of these turns that succeeded: the turn, the tool call id and the tool of each. Reads only the
     * matching tool results, never the content of other tool results.
     */
    @Query(value = """
            SELECT r.turn_id AS "turnId", r.payload -> 'message' ->> 'toolCallId' AS "callId",
                   r.payload -> 'message' ->> 'toolName' AS "tool"
            FROM conversation_entry r
            WHERE r.workspace_id = :workspaceId AND r.turn_id IN (:turnIds) AND
            """ + SUCCEEDED_LINK_RESULT, nativeQuery = true)
    List<ShownLinkCall> findShownLinkCalls(
            @Param("workspaceId") Long workspaceId, @Param("turnIds") Collection<UUID> turnIds);

    /**
     * The answers of these turns that still hold words: a person erasure redacts them when a turn claimed feedback. With
     * an owner, only those in the owner's conversations.
     */
    @Query(value = """
            SELECT e.id FROM conversation_entry e
            JOIN conversation c ON c.id = e.conversation_id AND c.workspace_id = e.workspace_id
            WHERE e.workspace_id = :workspaceId AND e.turn_id IN (:turnIds) AND e.kind = 'ANSWER'
              AND e.redacted_at IS NULL AND (CAST(:ownerAccountId AS bigint) IS NULL OR c.account_id = :ownerAccountId)
            ORDER BY e.id
            """, nativeQuery = true)
    List<UUID> findUnredactedAnswerIds(
            @Param("workspaceId") Long workspaceId,
            @Param("turnIds") Collection<UUID> turnIds,
            @Param("ownerAccountId") @Nullable Long ownerAccountId);

    /**
     * Whether each call of a tool that opens a source ended in an error, for these turns: the turn, the tool call id, the
     * tool, the error flag and whether the result was erased since. An erased result keeps the other fields. Reads only
     * these fields of the tool results, never their content.
     */
    @Query(value = """
            SELECT r.turn_id AS "turnId", r.payload -> 'message' ->> 'toolCallId' AS "callId",
                   r.payload -> 'message' ->> 'toolName' AS "tool",
                   COALESCE(r.payload -> 'message' ->> 'isError', 'false') = 'true' AS "error",
                   r.redacted_at IS NOT NULL AS "erased"
            FROM conversation_entry r
            WHERE r.workspace_id = :workspaceId AND r.conversation_id = :conversationId AND r.turn_id IN (:turnIds)
              AND r.kind = 'TOOL_RESULT'
              AND r.payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'search_conversation')
            """, nativeQuery = true)
    List<ToolOutcome> findToolOutcomes(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("turnIds") Collection<UUID> turnIds);

    /**
     * The calls of the tools that open a source, in these turns, in call order: the turn, the call id, the tool and the
     * {@code path} argument. It reads the assistant entries, which the page of messages leaves out when they hold only
     * calls, and no tool result.
     */
    @Query(value = """
            SELECT e.turn_id AS "turnId", c.block ->> 'id' AS "callId", c.block ->> 'name' AS "tool",
                   c.block -> 'arguments' ->> 'path' AS "path"
            FROM conversation_entry e
            CROSS JOIN LATERAL jsonb_array_elements(
                CASE WHEN jsonb_typeof(e.payload -> 'message' -> 'content') = 'array'
                     THEN e.payload -> 'message' -> 'content' ELSE '[]'::jsonb END) WITH ORDINALITY AS c(block, position)
            WHERE e.workspace_id = :workspaceId AND e.conversation_id = :conversationId AND e.turn_id IN (:turnIds)
              AND e.kind = 'ANSWER' AND e.redacted_at IS NULL AND c.block ->> 'type' = 'toolCall'
              AND c.block ->> 'name' IN ('read', 'bash', 'load_context', 'search_conversation')
            ORDER BY e.turn_id, e.seq, c.position
            """, nativeQuery = true)
    List<ToolCallRow> findOpeningCalls(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("turnIds") Collection<UUID> turnIds);

    /**
     * The answer messages of these turns in one conversation, oldest first: What Hephaestus used goes under the last one
     * that the app shows, which can lie on another page than the one being read.
     */
    List<ConversationEntry> findByWorkspaceIdAndConversationIdAndTurnIdInAndKindOrderBySeqAsc(
            Long workspaceId, UUID conversationId, Collection<UUID> turnIds, ConversationEntry.Kind kind);

    /** One row of {@link #findOpeningCalls}. */
    interface ToolCallRow {
        UUID getTurnId();

        String getCallId();

        String getTool();

        @Nullable
        String getPath();
    }

    /** One row of {@link #findToolOutcomes}. */
    interface ToolOutcome {
        UUID getTurnId();

        String getCallId();

        String getTool();

        boolean getError();

        boolean getErased();
    }

    /** One row of {@link #findShownLinkCalls}. */
    interface ShownLinkCall {
        UUID getTurnId();

        String getCallId();

        String getTool();
    }

    /** The successful link calls of these turns, keyed by turn, call id and tool. */
    default Set<ConversationPiEntries.ShownCall> shownLinkCalls(Long workspaceId, Collection<UUID> turnIds) {
        return findShownLinkCalls(workspaceId, turnIds).stream()
                .map(row -> new ConversationPiEntries.ShownCall(row.getTurnId(), row.getCallId(), row.getTool()))
                .collect(Collectors.toSet());
    }

    /**
     * The newest message on these surfaces before a sequence number that is not redacted: the developer's or Hephaestus's.
     */
    Optional<ConversationEntry>
            findFirstByWorkspaceIdAndConversationIdAndSeqLessThanAndKindInAndSurfaceInAndRedactedAtIsNullOrderBySeqDesc(
                    Long workspaceId,
                    UUID conversationId,
                    long seq,
                    Collection<ConversationEntry.Kind> kinds,
                    Collection<ConversationEntry.Surface> surfaces);

    /**
     * The newest message of these kinds on these surfaces before a sequence number, also a redacted one: an older message
     * must not stand in for one that was erased. A message without a text of its own counts only in a turn that is done:
     * its answer can be the words of a link. In a turn that failed or was stopped, it counts as no answer.
     */
    @Query("""
            SELECT e FROM ConversationEntry e
            WHERE e.workspaceId = :workspaceId AND e.conversationId = :conversationId AND e.seq < :seq
              AND e.kind IN :kinds AND e.surface IN :surfaces
              AND (e.text <> '' OR e.redactedAt IS NOT NULL OR EXISTS (
                SELECT t.id FROM ConversationTurn t
                WHERE t.id = e.turnId AND t.workspaceId = :workspaceId
                  AND t.status = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn.Status.DONE))
            ORDER BY e.seq DESC
            LIMIT 1
            """)
    Optional<ConversationEntry> findLastAnsweredOrRedacted(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("seq") long seq,
            @Param("kinds") Collection<ConversationEntry.Kind> kinds,
            @Param("surfaces") Collection<ConversationEntry.Surface> surfaces);

    @Query("""
            SELECT COUNT(e) AS count, MAX(e.createdAt) AS newest FROM ConversationEntry e
            WHERE e.workspaceId = :workspaceId AND e.conversationId = :conversationId AND e.seq > :afterSeq
              AND e.kind IN (de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.USER,
                             de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER)
              AND e.surface IN :surfaces AND e.redactedAt IS NULL
            """)
    MessageSpan findMessageSpan(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("afterSeq") long afterSeq,
            @Param("surfaces") Collection<ConversationEntry.Surface> surfaces);

    Optional<ConversationEntry> findByWorkspaceIdAndRequestId(Long workspaceId, String requestId);

    Optional<ConversationEntry> findByWorkspaceIdAndTurnIdAndKind(
            Long workspaceId, UUID turnId, ConversationEntry.Kind kind);

    /** The question of the account's ended turn on a surface, read with its owner check in one statement. */
    @Query("""
            SELECT q.id FROM ConversationEntry q, ConversationTurn t, Conversation c
            WHERE t.id = :turnId AND t.workspaceId = :workspaceId AND t.surface = :surface AND t.status IN :ended
              AND c.id = t.conversationId AND c.workspaceId = t.workspaceId AND c.accountId = :accountId
              AND q.turnId = t.id AND q.workspaceId = t.workspaceId AND q.kind = :kind
            """)
    Optional<UUID> findQuestionOfEndedTurn(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("turnId") UUID turnId,
            @Param("surface") ConversationTurn.Surface surface,
            @Param("ended") Collection<ConversationTurn.Status> ended,
            @Param("kind") ConversationEntry.Kind kind);

    /** The user question that starts this conversation work. */
    default ConversationEntry findStimulus(Long workspaceId, UUID turnId) {
        return findByWorkspaceIdAndTurnIdAndKind(workspaceId, turnId, ConversationEntry.Kind.USER)
                .orElseThrow(() -> new IllegalStateException("Conversation turn " + turnId + " has no stimulus"));
    }

    boolean existsByWorkspaceIdAndRequestId(Long workspaceId, String requestId);

    Optional<ConversationEntry> findByWorkspaceIdAndConversationIdAndSlackTs(
            Long workspaceId, UUID conversationId, String slackTs);

    /**
     * Stores Pi's entry for a question. A deleted question keeps no copy of its words, so a redacted row is skipped.
     * An edited question keeps Pi's entry with its current text, never the words the host read before the edit.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE conversation_entry
               SET payload = CASE WHEN edited_at IS NULL THEN CAST(:piEntry AS jsonb)
                   ELSE jsonb_set(CAST(:piEntry AS jsonb), '{message,content}', to_jsonb(text)) END
             WHERE id = :id AND workspace_id = :workspaceId AND redacted_at IS NULL
            """, nativeQuery = true)
    int recordPiEntry(@Param("workspaceId") Long workspaceId, @Param("id") UUID id, @Param("piEntry") String piEntry);

    /** Sets or clears the vote on one of Hephaestus's messages that is not erased. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE ConversationEntry e SET e.vote = :vote
            WHERE e.id = :id AND e.workspaceId = :workspaceId
              AND e.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER
              AND (e.surface <> de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Surface.SYSTEM
                   OR EXISTS (SELECT 1 FROM ConversationTurn t WHERE t.workspaceId = e.workspaceId AND t.id = e.turnId
                              AND t.status = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn.Status.DONE))
              AND e.redactedAt IS NULL
            """)
    int vote(
            @Param("workspaceId") Long workspaceId,
            @Param("id") UUID id,
            @Param("vote") ConversationEntry.@Nullable Vote vote);

    /**
     * Replaces the text of a developer's Slack message that is not deleted, and the words in Pi's stored copy of it,
     * so no earlier version stays. The database clock stamps the edit, as it stamps a turn's start.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            UPDATE conversation_entry
               SET text = :text, search_text = :text, edited_at = clock_timestamp(), revision = revision + 1,
                   payload = jsonb_set(payload, '{message,content}', to_jsonb(CAST(:text AS text)))
             WHERE id = :id AND workspace_id = :workspaceId AND kind = 'USER' AND surface = 'SLACK'
               AND redacted_at IS NULL
            """, nativeQuery = true)
    int editSlackMessage(@Param("workspaceId") Long workspaceId, @Param("id") UUID id, @Param("text") String text);

    List<ConversationEntry> findByWorkspaceIdAndTurnIdAndKindOrderBySeqAsc(
            Long workspaceId, UUID turnId, ConversationEntry.Kind kind);

    List<ConversationEntry> findByWorkspaceIdAndIdIn(Long workspaceId, Collection<UUID> ids);

    /** An entry, and the top-level message its thread replies to, or {@code null} in a main conversation. */
    interface EntryPlace {
        UUID getEntryId();

        @Nullable
        UUID getParentEntryId();
    }

    @Query("""
            SELECT e.id AS entryId, c.parentEntryId AS parentEntryId
            FROM ConversationEntry e, Conversation c
            WHERE e.workspaceId = :workspaceId AND e.id IN :ids AND e.redactedAt IS NULL
              AND c.id = e.conversationId AND c.workspaceId = :workspaceId
            """)
    List<EntryPlace> findUnredactedPlaces(@Param("workspaceId") Long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * A turn can copy any message it could read. Until those dependencies are known, a removal withholds all earlier
     * model output from replay. Developer messages are source entries. Old admissions start at zero.
     *
     * <p>While the data of a removed tool waits for its erasure date, {@code :removedAt} withholds every entry from
     * outside Hephaestus and the output of each turn from before the removal, which can copy one. A turn that ran during
     * the removal had read them too, so the time of the turn counts. A reconnect makes them readable again.
     */
    String MODEL_HISTORY = """
            ((e.kind = 'USER'
              OR COALESCE(CAST(t.admission ->> 'historyEpoch' AS bigint), 0) = scope.scope_epoch)
             AND (CAST(:removedAt AS timestamptz) IS NULL
                  OR (e.surface IN ('APP', 'SYSTEM')
                      AND (e.kind = 'USER'
                           OR COALESCE(t.created_at, e.created_at) > CAST(:removedAt AS timestamptz)))))
            """;

    String MODEL_HISTORY_JOINS = """
            JOIN conversation scope ON scope.workspace_id = e.workspace_id AND scope.account_id = e.account_id
                                   AND scope.parent_conversation_id IS NULL
            LEFT JOIN conversation_turn t ON t.workspace_id = e.workspace_id AND t.id = e.turn_id
            """;

    @Query(value = """
            SELECT e.id AS "id", e.conversation_id AS "conversationId", e.seq AS "seq", e.kind AS "kind",
                   e.surface AS "surface", e.turn_id AS "turnId",
                   e.payload ->> 'id' AS "piId",
                   CASE WHEN e.kind = 'SUMMARY' THEN e.payload ->> 'firstKeptEntryId' END AS "firstKept",
                   ((e.redacted_at IS NOT NULL AND e.kind NOT IN ('ANSWER', 'TOOL_RESULT'))
                    OR
            """ + UNPROVEN + """
                    OR NOT
            """ + MODEL_HISTORY + """
                   ) AS "omitted"
            FROM conversation_entry e
            """ + MODEL_HISTORY_JOINS + """
            WHERE e.workspace_id = :workspaceId AND e.conversation_id = :conversationId
            ORDER BY e.seq
            """, nativeQuery = true)
    List<Head> findHeadsByWorkspaceIdAndConversationId(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("removedAt") @Nullable Instant removedAt);

    interface ModelAnchor {
        UUID getId();

        Instant getCreatedAt();

        long getSeq();

        @Nullable
        String getText();
    }

    @Query(value = """
            SELECT e.id AS "id", e.created_at AS "createdAt", e.seq AS "seq",
                   CASE WHEN e.redacted_at IS NULL AND NOT
            """ + UNPROVEN + """
                    AND
            """ + MODEL_HISTORY + """
                   THEN e.text END AS "text"
            FROM conversation_entry e
            """ + MODEL_HISTORY_JOINS + """
            WHERE e.workspace_id = :workspaceId AND e.id IN (:ids)
            """, nativeQuery = true)
    List<ModelAnchor> findModelAnchors(
            @Param("workspaceId") long workspaceId,
            @Param("ids") Collection<UUID> ids,
            @Param("removedAt") @Nullable Instant removedAt);

    /**
     * A search hit: the message with its text. Of a text over 300 characters it holds an excerpt around the query's words,
     * or the start when the search has no query. {@code ts_headline} drops short words at both ends, so a short
     * message that starts with "No" would lose it.
     */
    interface SearchHit {
        UUID getId();

        UUID getConversationId();

        Instant getCreatedAt();

        String getSurface();

        String getKind();

        String getExcerpt();
    }

    /**
     * Full-text search over each message's own words ({@link ConversationEntry#getSearchText}), through the full-text index
     * {@code ix_conversation_entry_text_search}, in the messages on some surfaces of some conversations: the
     * developer's, Hephaestus's, never tool results, summaries, redacted entries or Hephaestus's
     * messages of unknown basis ({@link #UNPROVEN}). Without a query, the newest come first.
     */
    @Query(
            value = """
            SELECT e.id AS "id", e.conversation_id AS "conversationId", e.created_at AS "createdAt",
                   e.surface AS "surface", e.kind AS "kind",
                   CASE WHEN CAST(:#{#search.query()} AS text) IS NULL OR length(e.search_text) <= 300
                        THEN left(e.search_text, 300)
                        ELSE ts_headline('simple', e.search_text, websearch_to_tsquery('simple', CAST(:#{#search.query()} AS text)),
                                         'StartSel="",StopSel="",MaxFragments=1,MaxWords=50,MinWords=20')
                   END AS "excerpt"
            FROM conversation_entry e
            """ + MODEL_HISTORY_JOINS + """
            WHERE e.workspace_id = :workspaceId AND e.conversation_id IN (:conversationIds)
              AND e.surface IN (:surfaces) AND e.search_text <> ''
              AND (
            """ + SHOWN + """
              ) AND e.redacted_at IS NULL AND NOT
            """ + UNPROVEN + """
              AND
            """ + MODEL_HISTORY + """
              AND (CAST(:#{#search.query()} AS text) IS NULL
                   OR to_tsvector('simple', e.search_text) @@ websearch_to_tsquery('simple', CAST(:#{#search.query()} AS text)))
              AND (CAST(:#{#search.before()} AS timestamptz) IS NULL OR e.created_at < CAST(:#{#search.before()} AS timestamptz))
              AND (CAST(:#{#search.after()} AS timestamptz) IS NULL OR e.created_at > CAST(:#{#search.after()} AS timestamptz))
            ORDER BY CASE WHEN CAST(:#{#search.query()} AS text) IS NULL THEN 0
                          ELSE ts_rank(to_tsvector('simple', e.search_text),
                                       websearch_to_tsquery('simple', CAST(:#{#search.query()} AS text))) END DESC,
                     e.created_at DESC, e.id
            LIMIT
            """
                    + ConversationSearch.MAX_SEARCH_HITS,
            nativeQuery = true)
    List<SearchHit> searchByWorkspaceId(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationIds") Collection<UUID> conversationIds,
            @Param("surfaces") Collection<String> surfaces,
            @Param("search") ConversationSearch.SearchQuery search,
            @Param("removedAt") @Nullable Instant removedAt);

    /**
     * Each hit with the messages just before and after it: at most {@code around} on each side, written within an hour
     * of it, in the order of the conversation. The predicates on {@code e} are those of {@link
     * #searchByWorkspaceId}, so a message that a search may not return never comes as a neighbour either.
     */
    @Query(
            value = """
            SELECT near.hit_id AS "hitId", e.id AS "id", e.conversation_id AS "conversationId",
                   e.created_at AS "createdAt", e.surface AS "surface", e.kind AS "kind",
                   left(e.search_text, 300) AS "excerpt"
            FROM (
                SELECT hit.id AS hit_id, hit.created_at AS hit_at, side.id
                FROM conversation_entry hit
                CROSS JOIN LATERAL (
                    (SELECT n.id FROM conversation_entry n
                     WHERE n.workspace_id = hit.workspace_id AND n.conversation_id = hit.conversation_id
                       AND n.seq < hit.seq AND n.kind IN ('USER', 'ANSWER') AND n.search_text <> ''
                       AND n.surface IN (:surfaces)
                     ORDER BY n.seq DESC LIMIT :around)
                    UNION ALL
                    (SELECT n.id FROM conversation_entry n
                     WHERE n.workspace_id = hit.workspace_id AND n.conversation_id = hit.conversation_id
                       AND n.seq >= hit.seq AND (n.id = hit.id OR n.kind IN ('USER', 'ANSWER')) AND n.search_text <> ''
                       AND n.surface IN (:surfaces)
                     ORDER BY n.seq LIMIT :around + 1)) side
                WHERE hit.workspace_id = :workspaceId AND hit.id IN (:hitIds)) near
            JOIN conversation_entry e ON e.id = near.id
            """ + MODEL_HISTORY_JOINS + """
            WHERE e.workspace_id = :workspaceId AND e.surface IN (:surfaces)
              AND e.created_at BETWEEN near.hit_at - interval '1 hour' AND near.hit_at + interval '1 hour'
              AND (
            """ + SHOWN + """
              ) AND e.redacted_at IS NULL AND NOT
            """ + UNPROVEN + """
              AND
            """ + MODEL_HISTORY + """
              AND (CAST(:#{#search.before()} AS timestamptz) IS NULL OR e.created_at < CAST(:#{#search.before()} AS timestamptz))
              AND (CAST(:#{#search.after()} AS timestamptz) IS NULL OR e.created_at > CAST(:#{#search.after()} AS timestamptz))
            ORDER BY e.conversation_id, e.seq
            """,
            nativeQuery = true)
    List<MessageNearHit> findNearHits(
            @Param("workspaceId") long workspaceId,
            @Param("hitIds") Collection<UUID> hitIds,
            @Param("surfaces") Collection<String> surfaces,
            @Param("search") ConversationSearch.SearchQuery search,
            @Param("around") int around,
            @Param("removedAt") @Nullable Instant removedAt);

    /** The entries of a conversation tree that still hold words, of every kind and surface. */
    @Query(value = """
            SELECT e.id FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.redacted_at IS NULL
              AND e.conversation_id IN (
                  SELECT c.id FROM conversation c
                  WHERE c.workspace_id = :workspaceId AND (c.id = :mainId OR c.parent_conversation_id = :mainId))
            """, nativeQuery = true)
    List<UUID> findUnredactedIdsInTree(@Param("workspaceId") long workspaceId, @Param("mainId") UUID mainId);

    /** A direct link and a write must not reveal a cleared or unpublished message. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM conversation_entry e
             WHERE e.id = :entryId AND e.workspace_id = :workspaceId AND (""" + CLEARED + " OR " + UNPUBLISHED + "))", nativeQuery = true)
    boolean isHidden(@Param("workspaceId") long workspaceId, @Param("entryId") UUID entryId);

    interface UnredactedEntry {
        UUID getId();

        long getAccountId();
    }

    /** The entries among these that still hold words, each with the account that holds it now. */
    @Query(value = """
            SELECT id AS id, account_id AS "accountId" FROM conversation_entry
            WHERE workspace_id = :workspaceId AND id = ANY(CAST(:ids AS uuid[])) AND redacted_at IS NULL
            ORDER BY account_id, id
            """, nativeQuery = true)
    List<UnredactedEntry> findUnredactedOwners(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The entries of a conversation tree that were created at or before {@code through} and still hold words. */
    @Query(value = """
            SELECT e.id FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.redacted_at IS NULL
              AND e.created_at <= :through
              AND e.conversation_id IN (
                  SELECT c.id FROM conversation c
                  WHERE c.workspace_id = :workspaceId AND (c.id = :mainId OR c.parent_conversation_id = :mainId))
            """, nativeQuery = true)
    List<UUID> findUnredactedIdsInTreeThrough(
            @Param("workspaceId") long workspaceId, @Param("mainId") UUID mainId, @Param("through") Instant through);

    /** Whether the app still shows an entry of a conversation tree ({@link #SHOWN}). */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM conversation_entry e
             WHERE e.workspace_id = :workspaceId
               AND e.conversation_id IN (
                   SELECT c.id FROM conversation c
                   WHERE c.workspace_id = :workspaceId AND (c.id = :mainId OR c.parent_conversation_id = :mainId))
               AND
            """ + SHOWN + ")", nativeQuery = true)
    boolean hasShownInTree(@Param("workspaceId") long workspaceId, @Param("mainId") UUID mainId);

    /** Also the erased ones: what derives from an erased entry can still hold its words. */
    @Query("""
            SELECT e.id FROM ConversationEntry e
            WHERE e.workspaceId = :workspaceId AND e.surface = :surface
            """)
    List<UUID> findIdsByWorkspaceIdAndSurface(
            @Param("workspaceId") Long workspaceId, @Param("surface") ConversationEntry.Surface surface);

    /**
     * The entries, as a predicate on {@code e}, that may copy anyone's data in their workspace: the results of the
     * context folder's tools ({@link ConversationPiEntries#COPYING_TOOLS}), which read the turn's context documents and the
     * workspace's repositories. Hephaestus's messages that showed feedback about another person have their own erasure step
     * ({@code ConversationFeedbackCopyPersonDataStore}). A {@code search_conversation} result quotes the developer's own
     * conversation and goes with the entries it quotes.
     */
    String COPIES_PERSON_DATA = "e.kind = 'TOOL_RESULT' AND e.payload -> 'message' ->> 'toolName' IN "
            + "('read', 'bash', 'load_context', 'fetch_context')";

    interface CopyingToolResult {
        UUID getId();

        Instant getCreatedAt();
    }

    /**
     * The tool results of a workspace that can copy anyone's data: those not erased yet, and those written since
     * {@code erasedSince} that an earlier redaction erased, such as the Slack retention, which keeps the answers after
     * them. Without {@code erasedSince}, none of the erased ones.
     */
    @Query(value = """
            SELECT e.id AS "id", e.created_at AS "createdAt" FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId
              AND (e.redacted_at IS NULL OR e.created_at >= CAST(:erasedSince AS timestamptz))
              AND (CAST(:cutoff AS timestamptz) IS NULL OR e.created_at <= :cutoff)
              AND
            """ + COPIES_PERSON_DATA, nativeQuery = true)
    List<CopyingToolResult> findCopyingToolResults(
            @Param("workspaceId") long workspaceId,
            @Param("cutoff") @Nullable Instant cutoff,
            @Param("erasedSince") @Nullable Instant erasedSince);

    /**
     * The posted messages of Hephaestus among the rows {@code t}: each has a Slack timestamp. {@code q} is the question
     * or the historical system message that the post carries as metadata, and {@code m} the main conversation.
     */
    String POSTED = "conversation_entry t"
            + " JOIN conversation_entry q ON q.workspace_id=t.workspace_id"
            + " AND ((q.kind='USER' AND q.turn_id=t.turn_id) OR (q.surface='SYSTEM' AND q.id=t.id))"
            + " AND t.kind='ANSWER' AND t.slack_ts IS NOT NULL"
            + " JOIN conversation c ON c.id=t.conversation_id AND c.workspace_id=t.workspace_id"
            + " JOIN conversation m ON m.id=COALESCE(c.parent_conversation_id,c.id) AND m.workspace_id=c.workspace_id";

    /** What {@code ConversationSlackReplyLocators.delivery} reads of a {@link #POSTED} row: the recorded DM of the post, else the conversation's. */
    String POSTED_ROW = "jsonb_build_object('workspaceId',t.workspace_id,'ts',t.slack_ts,'question',q.id,"
            + "'after',q.slack_ts,'main',m.id,'team',CASE WHEN q.slack_post_team_id IS NULL OR q.slack_post_channel_id IS NULL"
            + " THEN m.slack_team_id ELSE q.slack_post_team_id END,"
            + "'channel',CASE WHEN q.slack_post_team_id IS NULL OR q.slack_post_channel_id IS NULL"
            + " THEN m.slack_channel_id ELSE q.slack_post_channel_id END,"
            + "'recorded',q.slack_post_team_id IS NOT NULL AND q.slack_post_channel_id IS NOT NULL)::text";

    /**
     * The answers among the rows {@code t} whose send was admitted and whose timestamp Hephaestus does not have. The
     * outbox knows which of them Slack refused ({@code ConversationSlackReplyLocators.unconfirmed}). Only an admitted Slack send records the DM on
     * its question, so each of these turns is a Slack turn.
     */
    String UNLINKED = "conversation_entry t"
            + " JOIN conversation_entry q ON q.turn_id=t.turn_id AND q.workspace_id=t.workspace_id"
            + " AND q.kind='USER' AND t.kind='ANSWER' AND q.slack_ts IS NOT NULL"
            + " AND q.slack_post_team_id IS NOT NULL AND q.slack_post_channel_id IS NOT NULL"
            + " JOIN conversation_turn v ON v.id=t.turn_id AND v.workspace_id=t.workspace_id AND v.status='DONE'"
            + " AND NOT EXISTS (SELECT 1 FROM conversation_entry p WHERE p.turn_id=t.turn_id"
            + " AND p.workspace_id=t.workspace_id AND p.kind='ANSWER' AND p.slack_ts IS NOT NULL)";

    String UNLINKED_ROW = "jsonb_build_object('workspaceId',t.workspace_id,'question',q.id,"
            + "'after',q.slack_ts,'team',q.slack_post_team_id,'channel',q.slack_post_channel_id)::text";

    /** The rows {@code t} of the account's own conversations, its main conversations and their threads. */
    String OWN_ROWS = " WHERE t.conversation_id IN (SELECT c.id FROM conversation c WHERE c.account_id = :account)"
            + " ORDER BY t.workspace_id,t.created_at,t.id";

    /** The account's {@link #POSTED} answers in every workspace, each as the JSON text {@link #POSTED_ROW}. */
    @WorkspaceAgnostic("A person's erasure lists the person's own Slack answers in every workspace")
    @Query(value = "SELECT " + POSTED_ROW + " FROM " + POSTED + OWN_ROWS, nativeQuery = true)
    List<String> findOwnPostedAnswers(@Param("account") long accountId);

    /** The posted answers to the questions that selected feedback copies name. */
    @Query(
            value = "SELECT " + POSTED_ROW + " FROM " + POSTED
                    + " WHERE t.workspace_id = :workspaceId AND q.id IN (:questions)",
            nativeQuery = true)
    List<String> findPostedAnswers(
            @Param("workspaceId") long workspaceId, @Param("questions") Collection<UUID> questions);

    /** The account's {@link #UNLINKED} answers in every workspace, each as the JSON text {@link #UNLINKED_ROW}. */
    @WorkspaceAgnostic("A person's erasure lists the person's own Slack answers in every workspace")
    @Query(value = "SELECT " + UNLINKED_ROW + " FROM " + UNLINKED + OWN_ROWS, nativeQuery = true)
    List<String> findOwnUnlinkedAnswers(@Param("account") long accountId);

    /** The account's messages and replies without link quotes, in every workspace, oldest first. */
    @WorkspaceAgnostic("The self-service export reads the account's own messages in every workspace")
    @Query(value = """
            SELECT e.id AS id, w.slug AS workspace, e.conversation_id AS conversationId, e.surface AS surface,
                   e.kind AS author, e.text AS text,
                   e.created_at AS writtenAt, e.edited_at AS editedAt
            FROM conversation_entry e
            JOIN conversation c ON c.id = e.conversation_id AND c.workspace_id = e.workspace_id
            JOIN workspace w ON w.id = c.workspace_id
            WHERE c.account_id = :accountId AND e.kind IN ('USER', 'ANSWER') AND e.redacted_at IS NULL
            ORDER BY c.created_at, c.id, e.seq
            """, nativeQuery = true)
    List<OwnMessage> findOwnMessages(@Param("accountId") long accountId);

    interface OwnMessage {
        UUID getId();

        String getWorkspace();

        UUID getConversationId();

        String getSurface();

        String getAuthor();

        String getText();

        Instant getWrittenAt();

        @Nullable
        Instant getEditedAt();
    }

    /**
     * An entry past its retention: its key, its workspace, its owner, when it was written, and the database clock when
     * it was read.
     */
    interface DueEntry {
        UUID getId();

        long getWorkspaceId();

        long getAccountId();

        Instant getDueAt();

        Instant getReadAt();
    }

    /**
     * A page of due entries, oldest first, as {@link DuePage} describes: every workspace's entries older than
     * {@code maxAgeSeconds} at the start of the database's current retention week for the entry kinds, or one
     * {@code workspaceId}'s copying tool results for the copy kinds. The sweep kinds ({@link DueWorkKind#ENTRY_RETENTION},
     * {@link DueWorkKind#COPY_RETENTION}) pass over the accounts that another transaction holds; the deadline kinds read
     * them. The owner function {@code mentoring_due_work} finds them whoever owns them, and returns no content.
     */
    @WorkspaceAgnostic("The retention sweep finds the due entries of every workspace, then erases each as its owner")
    @Query(value = """
            SELECT id, workspace_id AS "workspaceId", account_id AS "accountId", due_at AS "dueAt", now() AS "readAt"
            FROM public.mentoring_due_work(CAST(:#{#kind.name()} AS text), CAST(:maxAgeSeconds AS bigint),
                                           CAST(:workspaceId AS bigint),
                                           CAST(:#{#page.afterDue()} AS timestamptz), CAST(:#{#page.afterId()} AS uuid),
                                           CAST(:#{#page.skipWorkspaces()} AS bigint[]),
                                           CAST(:#{#page.skipAccounts()} AS bigint[]), :limit)
            ORDER BY due_at, id
            """, nativeQuery = true)
    List<DueEntry> findDueForRetention(
            @Param("maxAgeSeconds") long maxAgeSeconds,
            @Param("kind") DueWorkKind kind,
            @Param("workspaceId") @Nullable Long workspaceId,
            @Param("page") DuePage page,
            @Param("limit") int limit);

    /**
     * Where a page of due entries starts and whom it passes over.
     *
     * @param afterDue with {@code afterId}, the last entry of the previous page; both null for the first page
     * @param skip the people passed over, as (workspace, account)
     */
    record DuePage(@Nullable Instant afterDue, @Nullable UUID afterId, List<SkippedOwner> skip) {

        /** The first page, passing over nobody. */
        static final DuePage FIRST = new DuePage(null, null, List.of());

        public Long[] skipWorkspaces() {
            return skip.stream().map(SkippedOwner::workspaceId).toArray(Long[]::new);
        }

        public Long[] skipAccounts() {
            return skip.stream().map(SkippedOwner::accountId).toArray(Long[]::new);
        }
    }

    /** A person in a workspace that a page passes over. */
    record SkippedOwner(long workspaceId, long accountId) {}

    /** The person-data erasure step that redacts the entries of {@link #COPIES_PERSON_DATA}. */
    String COPIES_PERSON_DATA_STORE = "conversation_entry_tool_result_copy";

    @Query(value = """
            SELECT id FROM conversation_entry
            WHERE workspace_id = :workspaceId AND id = :entryId AND turn_id = :turnId
              AND kind = 'USER' AND redacted_at IS NULL
            FOR SHARE
            """, nativeQuery = true)
    Optional<UUID> lockUnredactedQuestion(
            @Param("workspaceId") long workspaceId, @Param("entryId") UUID entryId, @Param("turnId") UUID turnId);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM conversation_entry
             WHERE workspace_id = :workspaceId AND account_id = :accountId
               AND id = ANY(CAST(:ids AS uuid[])) AND redacted_at IS NULL)
            """, nativeQuery = true)
    boolean hasHistoryToRemove(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("ids") UUID[] ids);

    /** Locks the main conversation row of each tree that holds one of these entries, in id order. */
    @WorkspaceAgnostic("Person erasure and Slack removal redact entries by id across the workspaces they name")
    @Query(value = """
            SELECT c.id FROM conversation c
            WHERE c.id IN (
                SELECT COALESCE(t.parent_conversation_id, t.id)
                FROM conversation_entry e JOIN conversation t ON t.id = e.conversation_id
                WHERE e.id = ANY(CAST(:ids AS uuid[])))
            ORDER BY c.id
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    List<UUID> lockTreesOf(@Param("ids") UUID[] ids);

    /**
     * Removes the model's reasoning (its thinking blocks, and the thought signature of a tool call) from every assistant
     * message in each tree that holds one of these entries: its main conversation with the threads. No request reads
     * stored reasoning ({@link ConversationContextPathBuilder}), and the reasoning that a turn wrote after it read an
     * entry can hold that entry's words.
     */
    @WorkspaceAgnostic("Person erasure and Slack removal redact entries by id across the workspaces they name")
    @Modifying(flushAutomatically = true)
    @Query(value = """
            WITH roots AS (
                SELECT COALESCE(c.parent_conversation_id, c.id) AS id
                FROM conversation_entry x JOIN conversation c ON c.id = x.conversation_id
                WHERE x.id = ANY(CAST(:ids AS uuid[]))
            ), reasoning AS (
                SELECT e.id FROM conversation_entry e
                CROSS JOIN LATERAL jsonb_array_elements(
                    CASE WHEN jsonb_typeof(e.payload -> 'message' -> 'content') = 'array'
                         THEN e.payload -> 'message' -> 'content' ELSE jsonb_build_array() END) AS blocks (b)
                WHERE e.conversation_id IN (
                          SELECT t.id FROM conversation t
                          WHERE t.id IN (SELECT id FROM roots) OR t.parent_conversation_id IN (SELECT id FROM roots))
                  AND e.payload -> 'message' ->> 'role' = 'assistant'
                  AND (b ->> 'type' = 'thinking' OR b -> 'thoughtSignature' IS NOT NULL)
            )
            UPDATE conversation_entry e
               SET payload = jsonb_set(e.payload, '{message,content}', COALESCE((
                   SELECT jsonb_agg(
                       CASE WHEN jsonb_typeof(b) = 'object' THEN b - 'thoughtSignature' ELSE b END ORDER BY n)
                   FROM jsonb_array_elements(e.payload -> 'message' -> 'content') WITH ORDINALITY AS blocks (b, n)
                   WHERE b ->> 'type' IS DISTINCT FROM 'thinking'), jsonb_build_array()))
             WHERE e.id IN (SELECT id FROM reasoning)
            """, nativeQuery = true)
    int dropReasoningInTreesOf(@Param("ids") UUID[] ids);

    /** The entries among these that still hold words. */
    @WorkspaceAgnostic("Person erasure and Slack removal redact entries by id across the workspaces they name")
    @Query(value = """
            SELECT id FROM conversation_entry WHERE id = ANY(CAST(:ids AS uuid[])) AND redacted_at IS NULL
            """, nativeQuery = true)
    List<UUID> unredactedAmong(@Param("ids") UUID[] ids);

    /**
     * Locks the main conversation row of each tree of the workspace where an attempt read one of these sources ({@link
     * SourceKind}), in id order, as {@link #lockTreesOf} does: the tree of a turn whose current attempt holds a
     * row of one, and of an entry that an attempt with such a row stored.
     */
    @Query(value = """
            SELECT c.id FROM conversation c
            WHERE c.workspace_id = :workspaceId AND c.id IN (
                SELECT COALESCE(t.parent_conversation_id, t.id)
                FROM text_source b
                JOIN conversation_turn u ON u.basis_id = b.basis_id AND u.workspace_id = b.workspace_id
                JOIN conversation t ON t.id = u.conversation_id AND t.workspace_id = b.workspace_id
                WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
                  AND b.source_id = ANY(CAST(:ids AS varchar[]))
                UNION
                SELECT COALESCE(t.parent_conversation_id, t.id)
                FROM text_source b
                JOIN conversation_entry e ON e.basis_id = b.basis_id AND e.workspace_id = b.workspace_id
                JOIN conversation t ON t.id = e.conversation_id AND t.workspace_id = b.workspace_id
                WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
                  AND b.source_id = ANY(CAST(:ids AS varchar[])))
            ORDER BY c.id
            FOR NO KEY UPDATE
            """, nativeQuery = true)
    List<UUID> lockTreesOfSourceReaders(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("ids") String[] ids);

    /**
     * The entries that {@link #redactWithCopies} changes, as the CTE {@code targets}: one home for the redaction and for
     * the read of what a pending redaction will reach ({@link #findRedactionTargets}, #5668). Nothing in it reads what the
     * update writes. The tool results that can copy data, and the search results that can quote a message, are selected
     * in materialized CTEs before the joins that compare them with other entries. Under missing statistics, or
     * statistics that say almost no entry holds words (#5784), the planner would otherwise scan every target once per
     * answer, or every entry of the conversation once per message; an inlined CTE plans as that join again. The walk to
     * derived entries starts from one set of IDs: with {@code OR} between two sets, no index can find its first entries.
     */
    String REDACTION_TARGETS = """
            WITH RECURSIVE target AS (
                SELECT id, conversation_id, seq, kind, turn_id, payload, created_at FROM conversation_entry
                WHERE id = ANY(CAST(:targets AS uuid[]))
            ), copying AS MATERIALIZED (
                SELECT e.conversation_id, e.seq, e.turn_id, e.created_at FROM conversation_entry e
                WHERE e.id = ANY(CAST(:ids AS uuid[])) AND :withCopiedAnswers AND
            """ + COPIES_PERSON_DATA + """
            ), derived AS (
                SELECT a.id, a.conversation_id, a.seq, a.kind
                FROM copying e
                JOIN conversation c ON c.id = e.conversation_id OR c.parent_conversation_id = e.conversation_id
                JOIN conversation_entry a ON a.conversation_id = c.id
                WHERE a.kind = 'ANSWER' AND a.redacted_at IS NULL
                  AND ((a.conversation_id = e.conversation_id AND a.seq > e.seq)
                       OR (a.conversation_id <> e.conversation_id AND a.created_at > e.created_at)
                       OR a.turn_id = e.turn_id)
            ), messages AS (
                SELECT id, conversation_id, seq, kind FROM target
                UNION SELECT id, conversation_id, seq, kind FROM derived
            ), trees AS MATERIALIZED (
                SELECT DISTINCT COALESCE(mc.parent_conversation_id, mc.id) AS id
                FROM conversation mc WHERE mc.id IN (SELECT conversation_id FROM messages)
            ), searches AS MATERIALIZED (
                SELECT r.id, r.conversation_id, r.seq, t.id AS tree_id, CAST(r.payload AS text) AS payload
                FROM trees t
                JOIN conversation rc ON rc.id = t.id OR rc.parent_conversation_id = t.id
                JOIN conversation_entry r ON r.conversation_id = rc.id
                WHERE r.kind = 'TOOL_RESULT' AND r.redacted_at IS NULL
                  AND r.payload -> 'message' ->> 'toolName' = 'search_conversation'
            ), quoting AS (
                SELECT r.id, r.conversation_id, r.seq
                FROM searches r
                JOIN conversation mc ON COALESCE(mc.parent_conversation_id, mc.id) = r.tree_id
                JOIN messages m ON m.conversation_id = mc.id
                WHERE m.kind IN ('USER', 'ANSWER')
                  AND strpos(r.payload, CAST(m.id AS text)) > 0
            ), changed AS (
                SELECT id, conversation_id, seq FROM target
                UNION SELECT id, conversation_id, seq FROM quoting
                UNION SELECT id, conversation_id, seq FROM derived
            ), covering AS (
                SELECT s.id
                FROM conversation_entry s
                JOIN conversation sc ON sc.id = s.conversation_id
                WHERE s.kind = 'SUMMARY' AND s.redacted_at IS NULL
                  AND (sc.parent_conversation_id IN (SELECT conversation_id FROM changed)
                       OR EXISTS (
                           SELECT 1 FROM changed c
                           WHERE c.conversation_id = s.conversation_id
                             AND c.seq BETWEEN CAST(s.payload ->> 'fromSeq' AS bigint)
                                           AND CAST(s.payload ->> 'toSeq' AS bigint)))
                  AND s.conversation_id IN (
                      SELECT t.id FROM conversation t
                      WHERE t.id IN (SELECT conversation_id FROM changed)
                         OR t.parent_conversation_id IN (SELECT conversation_id FROM changed))
            ), dependent (id, workspace_id) AS (
                SELECT e.id, e.workspace_id FROM conversation_entry e
                WHERE :withDerivedAnswers
                  AND e.id IN (SELECT id FROM changed UNION SELECT id FROM covering
                               UNION SELECT unnest(CAST(:ids AS uuid[])))
                UNION
                SELECT d.id, d.workspace_id
                FROM dependent x
                JOIN text_source b ON b.entry_id = x.id AND b.workspace_id = x.workspace_id AND b.source_kind = 'ENTRY'
                JOIN conversation_entry d ON d.basis_id = b.basis_id AND d.workspace_id = b.workspace_id
            ), targets AS (
                SELECT id FROM changed WHERE :withTargets OR id NOT IN (SELECT id FROM target)
                UNION SELECT id FROM covering
                UNION SELECT d.id FROM dependent d JOIN conversation_entry e ON e.id = d.id
                      WHERE e.redacted_at IS NULL AND (:withTargets OR d.id NOT IN (SELECT id FROM target))
            )
            """;

    /**
     * Redacts these entries and their copies as {@link ConversationRedaction} describes; without {@code withTargets}, only
     * the copies. With {@code withCopiedAnswers}, it also redacts the answers after a tool result among {@code ids} that
     * can copy anyone's data ({@link #COPIES_PERSON_DATA}), which no basis records: the later ones of its conversation
     * and of its threads, and its own turn's. A tool result that an earlier redaction erased still leads to them, because
     * it keeps its row, its tool and its place. With {@code withDerivedAnswers}, it also redacts every entry derived from
     * one it redacts: the entries whose basis read one ({@link ConversationBasis}), then the entries derived from those, as far
     * as they reach. The walk passes through entries that an earlier redaction erased, also when one of {@code ids} is
     * one, because what derived from them before that redaction still holds their words. Only entries that still hold
     * words change.
     *
     * <p>{@code targets} are the entries among {@code ids} that held words when the caller locked their trees
     * ({@link #unredactedAmong}), so they are not tested for {@code redacted_at IS NULL} here. The planner would estimate
     * that test from the statistics, which say that almost no entry holds words once retention has erased most history,
     * and plan for almost no targets (#5784). A target that an earlier batch of the same erasure redacted stays a target,
     * so its copies are still found. The walk to derived entries starts from all of {@code ids}.
     *
     * <p>The account comes from the entry, which the foreign key keeps equal to its conversation's. With a join to the
     * conversation and no statistics, the planner expects few entries in it, starts from all of them, and scans the
     * targets once for each.
     */
    @WorkspaceAgnostic("Person erasure and Slack removal redact entries by id across the workspaces they name")
    @Query(value = REDACTION_TARGETS + """
            , updated AS (
            UPDATE conversation_entry e
               SET redacted_at = clock_timestamp(), text = '', search_text = '',
                   payload = CASE
                       WHEN e.payload IS NULL THEN NULL
                       WHEN e.kind = 'USER' THEN jsonb_build_object(
                           'type', e.payload -> 'type', 'id', e.payload -> 'id', 'parentId', e.payload -> 'parentId')
                       WHEN e.kind NOT IN ('ANSWER', 'TOOL_RESULT')
                           OR jsonb_typeof(e.payload -> 'message') IS DISTINCT FROM 'object' THEN NULL
                       ELSE jsonb_set(
                           e.payload #- '{message,details}', '{message,content}',
                           jsonb_build_array(jsonb_build_object('type', 'text', 'text', CAST(:erased AS text)))
                           || COALESCE((
                               SELECT jsonb_agg(jsonb_build_object(
                                   'type', 'toolCall', 'id', b ->> 'id', 'name', b ->> 'name',
                                   'arguments', jsonb_build_object()) ORDER BY n)
                               FROM jsonb_array_elements(
                                   CASE WHEN e.kind = 'ANSWER'
                                             AND jsonb_typeof(e.payload -> 'message' -> 'content') = 'array'
                                        THEN e.payload -> 'message' -> 'content'
                                        ELSE jsonb_build_array() END) WITH ORDINALITY AS blocks (b, n)
                               WHERE b ->> 'type' = 'toolCall'), jsonb_build_array()))
                   END
             WHERE e.id IN (SELECT id FROM targets)
            RETURNING e.id, e.redacted_at
            )
            SELECT e.id AS "id", e.workspace_id AS "workspaceId", e.conversation_id AS "conversationId",
                   e.account_id AS "accountId", e.kind AS "kind", e.turn_id AS "turnId",
                   (u.redacted_at IS NULL) AS "redactionPending"
            FROM targets t JOIN conversation_entry e ON e.id=t.id
            LEFT JOIN updated u ON u.id=e.id
            WHERE e.kind IN ('USER','ANSWER') OR u.redacted_at IS NULL
            ORDER BY e.workspace_id, e.turn_id, e.id
            """, nativeQuery = true)
    List<EntryRef> redactWithCopies(
            @Param("ids") UUID[] ids,
            @Param("targets") UUID[] targets,
            @Param("erased") String erased,
            @Param("withTargets") boolean withTargets,
            @Param("withCopiedAnswers") boolean withCopiedAnswers,
            @Param("withDerivedAnswers") boolean withDerivedAnswers);

    /**
     * The entries among {@code among} that {@link #redactWithCopies} with these arguments and {@code withTargets} would
     * change now, without changing them: the account export leaves out what a pending person-erasure step will redact
     * (#5668). It takes no lock; the export's fence orders it against the step.
     */
    @WorkspaceAgnostic("The self-service export reads what a person erasure will redact across the workspaces it names")
    @Query(value = REDACTION_TARGETS + """
            SELECT id FROM targets WHERE id = ANY(CAST(:among AS uuid[]))
            """, nativeQuery = true)
    List<UUID> findRedactionTargets(
            @Param("ids") UUID[] ids,
            @Param("targets") UUID[] targets,
            @Param("withTargets") boolean withTargets,
            @Param("withCopiedAnswers") boolean withCopiedAnswers,
            @Param("withDerivedAnswers") boolean withDerivedAnswers,
            @Param("among") UUID[] among);

    /** The entries among these that lie in a conversation of the account, in any workspace. */
    @WorkspaceAgnostic("The self-service export reads the account's own entries in every workspace")
    @Query(value = """
            SELECT e.id FROM conversation_entry e
            JOIN conversation c ON c.id = e.conversation_id AND c.workspace_id = e.workspace_id
            WHERE e.id = ANY(CAST(:ids AS uuid[])) AND c.account_id = :accountId
            """, nativeQuery = true)
    List<UUID> ownedAmong(@Param("ids") UUID[] ids, @Param("accountId") long accountId);

    /**
     * Whether an entry of this conversation, or of the main conversation of this thread, was edited at or after
     * {@code since}: the entries that a turn's path reads.
     */
    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM conversation_entry e
                JOIN conversation c ON c.id = :conversationId AND c.workspace_id = :workspaceId
                WHERE e.workspace_id = :workspaceId AND e.edited_at >= :since
                  AND (e.conversation_id = c.id OR e.conversation_id = c.parent_conversation_id))
            """, nativeQuery = true)
    boolean editedInPathSince(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("since") Instant since);

    /** How many of these entries are redacted, or were edited at or after {@code since}. */
    @Query(value = """
            SELECT COUNT(*) FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.id = ANY(CAST(:ids AS uuid[]))
              AND (e.redacted_at IS NOT NULL OR e.edited_at >= :since)
            """, nativeQuery = true)
    long countRedactedOrEditedSince(
            @Param("workspaceId") Long workspaceId, @Param("ids") UUID[] ids, @Param("since") Instant since);

    /**
     * How many entries that a new summary of {@code conversationId} may have read ({@link ConversationRedaction}) were
     * redacted or edited at or after {@code since}.
     */
    @WorkspaceAgnostic("The summary's conversation already names the workspace")
    @Query(value = """
            SELECT COUNT(*) FROM conversation_entry e
            JOIN conversation c ON c.id = :conversationId
            WHERE (e.redacted_at >= :since OR e.edited_at >= :since)
              AND ((e.conversation_id = c.id AND e.seq BETWEEN :fromSeq AND :toSeq)
                   OR e.conversation_id = c.parent_conversation_id)
            """, nativeQuery = true)
    long countChangedSinceInCoverage(
            @Param("conversationId") UUID conversationId,
            @Param("fromSeq") long fromSeq,
            @Param("toSeq") long toSeq,
            @Param("since") Instant since);

    /** Read under the conversation lock: the last sequence number taken, {@code 0} for an empty conversation. */
    @Query("""
            SELECT COALESCE(MAX(e.seq), 0) FROM ConversationEntry e
            WHERE e.workspaceId = :workspaceId AND e.conversationId = :conversationId
            """)
    long findMaxSeqByWorkspaceIdAndConversationId(
            @Param("workspaceId") Long workspaceId, @Param("conversationId") UUID conversationId);

    @Query(
            "SELECT e.id FROM ConversationEntry e WHERE e.workspaceId=:workspaceId AND e.id IN (:ids) AND e.redactedAt IS NULL")
    List<UUID> findUnredactedIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * The questions, named by these entries or through one of their answers, whose turn has answers and none left
     * unredacted: a redaction took back everything its Slack reply could carry.
     */
    @Query(value = """
            SELECT q.id FROM conversation_entry q
            WHERE q.workspace_id = :workspaceId AND q.kind = 'USER'
              AND q.turn_id IN (
                  SELECT e.turn_id FROM conversation_entry e
                  WHERE e.workspace_id = :workspaceId AND e.id = ANY(CAST(:ids AS uuid[]))
                    AND e.kind IN ('USER', 'ANSWER'))
              AND EXISTS (SELECT 1 FROM conversation_entry a
                  WHERE a.workspace_id = q.workspace_id AND a.turn_id = q.turn_id AND a.kind = 'ANSWER')
              AND NOT EXISTS (SELECT 1 FROM conversation_entry a
                  WHERE a.workspace_id = q.workspace_id AND a.turn_id = q.turn_id AND a.kind = 'ANSWER'
                    AND a.redacted_at IS NULL)
            """, nativeQuery = true)
    List<UUID> findQuestionsWithEveryAnswerRedacted(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * An erased question whose Slack reply goes too.
     *
     * @param deletedAt when the question was erased
     * @param questionTs the Slack timestamp of the question
     * @param parentEntryId the entry whose Slack thread holds the reply; null at the top level of the DM
     * @param threadTs the Slack timestamp of that entry
     * @param answerTs the Slack timestamp of its answer, which outlives the outbox row; null when only that row knows it
     */
    record DeletedQuestion(
            UUID id,
            long accountId,
            String teamId,
            String channelId,
            Instant deletedAt,
            @Nullable String questionTs,
            @Nullable UUID parentEntryId,
            @Nullable String threadTs,
            @Nullable String answerTs) {}

    /**
     * The erased questions among these whose Slack reply goes too: no answer of the turn is left, and the conversation
     * still knows its Slack DM, which a disconnect clears. The DM is the one that the send of the reply recorded.
     */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryRepository$DeletedQuestion(
                q.id, q.accountId, q.slackPostTeamId, q.slackPostChannelId, q.redactedAt, q.slackTs, c.parentEntryId,
                (SELECT t.slackTs FROM ConversationEntry t
                 WHERE t.workspaceId = c.workspaceId AND t.id = c.parentEntryId),
                (SELECT MAX(p.slackTs) FROM ConversationEntry p
                 WHERE p.workspaceId = q.workspaceId AND p.turnId = q.turnId
                   AND p.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER))
            FROM ConversationEntry q, Conversation c, Conversation m
            WHERE q.workspaceId = :workspaceId AND q.id IN :ids
              AND q.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.USER
              AND q.redactedAt IS NOT NULL
              AND q.slackPostTeamId IS NOT NULL AND q.slackPostChannelId IS NOT NULL
              AND c.id = q.conversationId AND c.workspaceId = q.workspaceId
              AND m.id = COALESCE(c.parentConversationId, c.id) AND m.workspaceId = c.workspaceId
              AND m.slackChannelId IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM ConversationEntry a
                  WHERE a.workspaceId = q.workspaceId AND a.turnId = q.turnId AND a.redactedAt IS NULL
                    AND a.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER)
            """)
    List<DeletedQuestion> findDeletedSlackQuestions(
            @Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * Whether a confirmed Slack answer preceded this question in the conversation. A turn whose question or answer was
     * erased does not count: its timestamp can be of a note without the AI line, or of a message that left Slack.
     */
    @Query("""
        SELECT COUNT(e) > 0 FROM ConversationEntry e
        WHERE e.workspaceId = :workspaceId AND e.conversationId = :conversationId
          AND e.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER AND e.slackTs IS NOT NULL
          AND e.redactedAt IS NULL
          AND EXISTS (SELECT q.id FROM ConversationEntry q WHERE q.workspaceId = e.workspaceId
              AND q.turnId = e.turnId AND q.seq < :seq AND q.redactedAt IS NULL
              AND q.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.USER
              AND q.surface = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Surface.SLACK)
        """)
    boolean answeredInSlackBefore(
            @Param("workspaceId") Long workspaceId,
            @Param("conversationId") UUID conversationId,
            @Param("seq") long seq);

    @Modifying
    @Query(
            "UPDATE ConversationEntry e SET e.slackTs = :ts WHERE e.id = :id AND e.workspaceId = :workspaceId AND e.redactedAt IS NULL")
    int setSlackTs(@Param("workspaceId") Long workspaceId, @Param("id") UUID id, @Param("ts") String ts);

    /** Also on a redacted answer: the timestamp is no text, and only it lets an erasure delete the message in Slack. */
    @Modifying
    @Query("UPDATE ConversationEntry e SET e.slackTs = :ts WHERE e.workspaceId = :workspaceId AND e.turnId = :turnId"
            + " AND e.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER"
            + " AND e.slackTs IS NULL AND e.seq = (SELECT MAX(a.seq) FROM ConversationEntry a"
            + " WHERE a.workspaceId = :workspaceId AND a.turnId = :turnId"
            + " AND a.kind = de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry.Kind.ANSWER)")
    int setSlackTsOfLastAnswer(
            @Param("workspaceId") Long workspaceId, @Param("turnId") UUID turnId, @Param("ts") String ts);

    @Modifying
    @Query("UPDATE ConversationEntry e SET e.slackPostTeamId = :team, e.slackPostChannelId = :channel"
            + " WHERE e.id = :id AND e.workspaceId = :workspaceId")
    int setSlackPostDestination(
            @Param("workspaceId") Long workspaceId,
            @Param("id") UUID id,
            @Param("team") String team,
            @Param("channel") String channel);

    @Modifying
    @Query("UPDATE ConversationEntry e SET e.slackPostTeamId = NULL, e.slackPostChannelId = NULL"
            + " WHERE e.id = :id AND e.workspaceId = :workspaceId")
    int clearSlackPostDestination(@Param("workspaceId") Long workspaceId, @Param("id") UUID id);
}
