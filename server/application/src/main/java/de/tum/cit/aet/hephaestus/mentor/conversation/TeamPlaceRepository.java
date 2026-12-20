package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The statements of a post to a team thread. {@link TeamPlaceWriter} owns their order for Hephaestus's messages and
 * {@link TeamQuestionService} for a member's.
 */
interface TeamPlaceRepository extends Repository<TeamThread, UUID> {

    String POSTED = "SELECT m.id, m.thread_id, m.team_id, t.review_id, m.kind, m.status, m.body_digest, m.seq"
            + " FROM team_message m JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id"
            + " WHERE m.workspace_id = :workspaceId";

    String THREAD = "SELECT id FROM team_thread WHERE workspace_id = :workspaceId AND team_id = :teamId"
            + " AND review_id = :reviewId";

    @WorkspaceAgnostic("Reads a setting of the current transaction and no table")
    @NativeQuery("SELECT current_setting('transaction_isolation')")
    String findIsolation();

    @WorkspaceAgnostic("Reads a setting of the current transaction and no table")
    @NativeQuery("SELECT current_setting('lock_timeout')")
    String findLockBound();

    /** Bounds each wait of the rest of the transaction. */
    @WorkspaceAgnostic("Sets a bound of the current transaction and reads no table")
    @NativeQuery("SELECT set_config('lock_timeout', :bound, true)")
    String boundLocks(@Param("bound") String bound);

    @NativeQuery(POSTED + " AND m.request_id = :requestId")
    Optional<Posted> findByRequest(@Param("workspaceId") long workspaceId, @Param("requestId") UUID requestId);

    @NativeQuery(POSTED + " AND m.thread_id = :threadId AND m.kind = 'REVIEW_FEEDBACK'")
    Optional<Posted> findFeedback(@Param("workspaceId") long workspaceId, @Param("threadId") UUID threadId);

    @Modifying
    @Query(value = """
            INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)
            VALUES (gen_random_uuid(), :workspaceId, :teamId, 'REVIEW', :reviewId, 0, clock_timestamp())
            ON CONFLICT (review_id) DO NOTHING
            """, nativeQuery = true)
    int insertThreadIfAbsent(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    /** For a thread that this transaction created and that holds no message. */
    @Modifying
    @Query(value = "DELETE FROM team_thread WHERE workspace_id = :workspaceId AND id = :threadId", nativeQuery = true)
    void deleteThread(@Param("workspaceId") long workspaceId, @Param("threadId") UUID threadId);

    @NativeQuery(THREAD)
    Optional<UUID> findThread(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    @NativeQuery(THREAD + " FOR NO KEY UPDATE")
    Optional<UUID> lockThread(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    @NativeQuery(THREAD + " FOR NO KEY UPDATE SKIP LOCKED")
    Optional<UUID> tryLockThread(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    @NativeQuery("UPDATE team_thread SET last_seq = last_seq + 1"
            + " WHERE workspace_id = :workspaceId AND id = :threadId RETURNING last_seq")
    Optional<Long> advance(@Param("workspaceId") long workspaceId, @Param("threadId") UUID threadId);

    /** The time is taken after the thread lock, so the order of the messages is also the order of their times. */
    @Modifying
    @Query(value = """
            INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, request_id, status, body,
                body_digest, choice_problem_id, choice_practice_id, choice_problem_identity, choice, revisits,
                created_at)
            VALUES (:#{#m.id()}, :#{#m.workspaceId()}, :#{#m.teamId()}, :#{#m.threadId()}, :#{#m.seq()}, :#{#m.kind()},
                :#{#m.requestId()}, :#{#m.status()}, CAST(:#{#m.body()} AS text), CAST(:#{#m.bodyDigest()} AS text),
                CAST(:#{#m.choiceProblemId()} AS uuid), CAST(:#{#m.choicePracticeId()} AS bigint),
                CAST(:#{#m.choiceProblemIdentity()} AS text), CAST(:#{#m.choice()} AS jsonb),
                CAST(:#{#m.revisits()} AS jsonb), clock_timestamp())
            """, nativeQuery = true)
    void insertMessage(@Param("m") NewMessage message);

    @NativeQuery("SELECT m.id, m.seq, m.author_account_id, m.body, m.created_at FROM team_message m"
            + " WHERE m.workspace_id = :workspaceId AND m.id = :messageId AND m.kind = 'MEMBER'")
    Optional<MemberMessage> findMemberMessage(
            @Param("workspaceId") long workspaceId, @Param("messageId") UUID messageId);

    /** As {@link #insertMessage}, for a member's words. The database admits only a current member of the team. */
    @Modifying
    @Query(value = """
            INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body, created_at)
            VALUES (:#{#m.id()}, :#{#m.workspaceId()}, :#{#m.teamId()}, :#{#m.threadId()}, :#{#m.seq()}, 'MEMBER',
                :#{#m.authorAccountId()}, :#{#m.body()}, clock_timestamp())
            """, nativeQuery = true)
    void insertMemberMessage(@Param("m") NewMemberMessage message);

    /**
     * Takes the words and the name from the asker's own question, as their erasure does. A trigger then redacts what
     * rests on it, so the caller holds the team redaction lock.
     */
    @Modifying
    @Query(
            value = "UPDATE team_message SET author_account_id = NULL, body = NULL, redacted_at = clock_timestamp()"
                    + " WHERE workspace_id = :workspaceId AND team_id = :teamId AND id = :messageId AND kind = 'MEMBER'"
                    + " AND author_account_id = :author",
            nativeQuery = true)
    int emptyMemberMessage(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("messageId") UUID messageId,
            @Param("author") long author);

    /** The team and the author of the workspace's question with this id, unless it is empty. */
    @NativeQuery("SELECT m.team_id, m.author_account_id FROM team_message m WHERE m.workspace_id = :workspaceId"
            + " AND m.id = :messageId AND m.kind = 'MEMBER' AND m.author_account_id IS NOT NULL")
    Optional<AuthoredQuestion> findAuthoredQuestion(
            @Param("workspaceId") long workspaceId, @Param("messageId") UUID messageId);

    record AuthoredQuestion(UUID teamId, long authorAccountId) {}

    /** Whether the thread holds a member's message with this id that a withdrawal or an erasure emptied. */
    @NativeQuery(
            "SELECT EXISTS (SELECT 1 FROM team_message m WHERE m.workspace_id = :workspaceId"
                    + " AND m.thread_id = :threadId AND m.id = :messageId AND m.kind = 'MEMBER' AND m.author_account_id IS NULL)")
    boolean existsEmptyMemberMessage(
            @Param("workspaceId") long workspaceId,
            @Param("threadId") UUID threadId,
            @Param("messageId") UUID messageId);

    @NativeQuery("SELECT EXISTS (SELECT 1 FROM team_message m WHERE m.workspace_id = :workspaceId"
            + " AND m.thread_id = :threadId AND m.id = :messageId AND m.kind = 'MEMBER'"
            + " AND m.author_account_id = :author)")
    boolean existsMemberMessage(
            @Param("workspaceId") long workspaceId,
            @Param("threadId") UUID threadId,
            @Param("messageId") UUID messageId,
            @Param("author") long author);

    /**
     * The kinds of the sources that do not name a standing target of the team, by the rule that admits a source at its
     * insert. It takes no lock. A kind without a rule is not listed, so its insert fails loudly as the defect it is.
     * {@code sources} is as for {@link #insertSources}.
     */
    @NativeQuery("SELECT DISTINCT s.kind FROM jsonb_to_recordset(CAST(:sources AS jsonb))"
            + " AS s(kind text, \"refId\" uuid)"
            + " WHERE public.team_message_source_stands(:workspaceId, :teamId, s.kind, s.\"refId\") IS FALSE")
    List<String> findNotStanding(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("sources") String sources);

    /** Inserts the sources in the order of the array. {@code sources} is a JSON array of {@link NewSource}. */
    @Modifying
    @Query(value = """
            INSERT INTO team_message_source(message_id, workspace_id, team_id, ordinal, kind, ref_id, ref_revision,
                ref_at, cited, anchor_snapshot_id, anchor_element_id)
            SELECT :messageId, :workspaceId, :teamId, s.ordinal, s.kind, s."refId", s."refRevision", s."refAt",
                s.cited, s."anchorSnapshotId", s."anchorElementId"
            FROM jsonb_to_recordset(CAST(:sources AS jsonb)) AS s(ordinal integer, kind text, "refId" text,
                "refRevision" text, "refAt" timestamptz, cited boolean, "anchorSnapshotId" uuid,
                "anchorElementId" text)
            """, nativeQuery = true)
    void insertSources(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("messageId") UUID messageId,
            @Param("sources") String sources);

    /** A stored message of Hephaestus. {@code bodyDigest} is null without content, also after a redaction. */
    record Posted(
            UUID id,
            UUID threadId,
            UUID teamId,
            UUID reviewId,
            String kind,
            String status,
            @Nullable String bodyDigest,
            long seq) {}

    /** A member's stored message. An erased one has no author and no body. */
    record MemberMessage(
            UUID id,
            long seq,
            @Nullable Long authorAccountId,
            @Nullable String body,
            Instant createdAt) {}

    record NewMemberMessage(
            UUID id, long workspaceId, UUID teamId, UUID threadId, long seq, long authorAccountId, String body) {}

    record NewMessage(
            UUID id,
            long workspaceId,
            UUID teamId,
            UUID threadId,
            long seq,
            String kind,
            UUID requestId,
            String status,
            @Nullable String body,
            @Nullable String bodyDigest,
            @Nullable UUID choiceProblemId,
            @Nullable Long choicePracticeId,
            @Nullable String choiceProblemIdentity,
            @Nullable String choice,
            @Nullable String revisits) {}

    record NewSource(
            int ordinal,
            String kind,
            String refId,
            String refRevision,
            Instant refAt,
            boolean cited,
            @Nullable UUID anchorSnapshotId,
            @Nullable String anchorElementId) {}
}
