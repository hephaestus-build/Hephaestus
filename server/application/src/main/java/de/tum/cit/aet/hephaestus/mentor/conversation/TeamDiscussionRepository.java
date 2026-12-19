package de.tum.cit.aet.hephaestus.mentor.conversation;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The rows of a review's discussion, as a reader reads them. */
interface TeamDiscussionRepository extends Repository<TeamMessage, UUID> {

    @NativeQuery("SELECT id, team_id FROM team_thread WHERE workspace_id = :workspaceId AND review_id =" + " :reviewId")
    Optional<ThreadRow> findThread(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    String MESSAGE_FIELDS = """
        SELECT m.id, m.seq, m.kind, m.status, m.author_account_id, m.body, m.choice_problem_id,
               m.choice_practice_id, m.choice::text, m.revisits::text, m.created_at, m.redacted_at
        FROM team_message m
        """;

    @NativeQuery(MESSAGE_FIELDS + """
        WHERE m.workspace_id = :workspaceId AND m.thread_id = :threadId AND m.seq > :after
        ORDER BY m.seq
        LIMIT :limit
        """)
    List<MessageRow> findPage(
            @Param("workspaceId") long workspaceId,
            @Param("threadId") UUID threadId,
            @Param("after") long after,
            @Param("limit") int limit);

    /** The roots and all the messages they rest on. UNION visits each id once, also in a cycle. */
    @NativeQuery("""
        WITH RECURSIVE reachable(id) AS (
            SELECT m.id FROM team_message m
            WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId AND m.id IN (:roots)
            UNION
            SELECT target.id
            FROM reachable r
            JOIN team_message_source s ON s.message_id = r.id
            JOIN team_message target ON target.id = CAST(s.ref_id AS uuid)
            WHERE s.workspace_id = :workspaceId AND s.team_id = :teamId AND s.kind = 'MESSAGE'
              AND target.workspace_id = :workspaceId AND target.team_id = :teamId
        )
        """ + MESSAGE_FIELDS + """
        JOIN reachable r ON r.id = m.id
        WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId
        """)
    List<MessageRow> findReachable(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("roots") Collection<UUID> roots);

    @NativeQuery("""
        SELECT s.message_id, s.ordinal, s.kind, s.ref_id, s.cited, s.anchor_snapshot_id, s.anchor_element_id
        FROM team_message_source s
        WHERE s.workspace_id = :workspaceId AND s.team_id = :teamId AND s.message_id IN (:messageIds)
        ORDER BY s.message_id, s.ordinal
        """)
    List<SourceRow> findSources(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("messageIds") Collection<UUID> messageIds);

    /** A member's message of the team that still has its words and its author, with the review of its thread. */
    @NativeQuery("""
        SELECT m.id, t.review_id, m.thread_id, m.seq, m.author_account_id, m.body, m.created_at
        FROM team_message m
        JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id AND t.team_id = m.team_id
        WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId AND m.id = :messageId AND m.kind = 'MEMBER'
          AND m.redacted_at IS NULL AND m.body IS NOT NULL AND m.author_account_id IS NOT NULL
        """)
    Optional<QuestionRow> findQuestion(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("messageId") UUID messageId);

    /**
     * The thread's messages before {@code seq} that show their words, newest first: a member's message with its words
     * and its author, and a composed message of Hephaestus. A redacted message shows nothing.
     */
    @NativeQuery("""
        SELECT m.id, m.seq, m.kind, m.body, m.created_at
        FROM team_message m
        WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId AND m.thread_id = :threadId AND m.seq < :seq
          AND m.redacted_at IS NULL AND m.body IS NOT NULL
          AND ((m.kind = 'MEMBER' AND m.author_account_id IS NOT NULL) OR (m.kind <> 'MEMBER' AND m.status = 'COMPOSED'))
        ORDER BY m.seq DESC
        LIMIT :limit
        """)
    List<EarlierRow> findBefore(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("threadId") UUID threadId,
            @Param("seq") long seq,
            @Param("limit") int limit);

    record ThreadRow(UUID id, UUID teamId) {}

    record QuestionRow(
            UUID id, UUID reviewId, UUID threadId, long seq, long authorAccountId, String body, Instant createdAt) {}

    record EarlierRow(UUID id, long seq, String kind, String body, Instant createdAt) {}

    record MessageRow(
            UUID id,
            long seq,
            String kind,
            @Nullable String status,
            @Nullable Long authorAccountId,
            @Nullable String body,
            @Nullable UUID choiceProblemId,
            @Nullable Long choicePracticeId,
            @Nullable String choice,
            @Nullable String revisits,
            Instant createdAt,
            @Nullable Instant redactedAt) {}

    record SourceRow(
            UUID messageId,
            int ordinal,
            String kind,
            String refId,
            boolean cited,
            @Nullable UUID anchorSnapshotId,
            @Nullable String anchorElementId) {}
}
