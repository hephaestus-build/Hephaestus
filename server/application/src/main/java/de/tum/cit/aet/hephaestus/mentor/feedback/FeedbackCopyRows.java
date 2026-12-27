package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository.ChatCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository.RemovableCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository.UnsettledClaim;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional
interface FeedbackCopyRows extends Repository<FeedbackCopy, UUID> {
    Optional<FeedbackCopy> findById(UUID id);

    <S extends FeedbackCopy> List<S> saveAllAndFlush(Iterable<S> copies);

    void flush();

    @Query(value = """
 SELECT id FROM feedback_copy WHERE workspace_id=:workspaceId AND kind<>'CHAT_TURN'
 AND ((:copiesOnly AND id=ANY(CAST(:ids AS uuid[]))) OR (NOT :copiesOnly AND feedback_id=ANY(CAST(:ids AS uuid[]))))
 ORDER BY id FOR UPDATE
 """, nativeQuery = true)
    List<UUID> commentsToDelete(long workspaceId, UUID[] ids, boolean copiesOnly);

    /** The threads that go with the copies, of every kind, that {@link #eraseCopies} or {@link #eraseTexts} deletes. */
    @Query(value = """
 SELECT t.id FROM feedback_thread_resolution t WHERE t.workspace_id=:workspaceId
 AND t.copy_id IN (SELECT c.id FROM feedback_copy c WHERE c.workspace_id=:workspaceId
 AND ((:copiesOnly AND c.id=ANY(CAST(:ids AS uuid[]))) OR (NOT :copiesOnly AND c.feedback_id=ANY(CAST(:ids AS uuid[])))))
 ORDER BY t.id FOR UPDATE OF t
 """, nativeQuery = true)
    List<UUID> threadsOfCopies(long workspaceId, UUID[] ids, boolean copiesOnly);

    @Query(value = """
 SELECT id FROM feedback_thread_resolution WHERE workspace_id=:workspaceId
 AND id=ANY(CAST(:ids AS uuid[])) ORDER BY id FOR UPDATE
 """, nativeQuery = true)
    List<UUID> threadsToDelete(long workspaceId, UUID[] ids);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "DELETE FROM feedback_copy WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS uuid[]))",
            nativeQuery = true)
    int eraseCopies(long workspaceId, UUID[] ids);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "DELETE FROM feedback WHERE workspace_id=:workspaceId AND id=ANY(CAST(:ids AS uuid[]))",
            nativeQuery = true)
    int eraseTexts(long workspaceId, UUID[] ids);

    @Query(value = """
 SELECT c.feedback_id AS "feedbackId", CASE WHEN cp.state='POSTED' AND cp.seen='GONE' THEN 'RETRACTED' ELSE coalesce(cp.state,c.chat_state) END AS state, count(*) AS total, count(c.body) AS bodies
 FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
 JOIN feedback f ON f.workspace_id=c.workspace_id AND f.id=c.feedback_id
 WHERE c.workspace_id=:workspaceId AND c.feedback_id IN (:feedbackIds)
 AND NOT (f.destination='ON_WORK' AND coalesce(f.stop_reason IN (:reasons),false))
 AND NOT (coalesce(coalesce(cp.stop_reason,c.stop_reason) IN (:reasons),false) AND NOT coalesce(f.stop_reason IN (:reasons),false))
 GROUP BY c.feedback_id, 2
 """, nativeQuery = true)
    List<CountRow> counts(long workspaceId, Collection<UUID> feedbackIds, Set<String> reasons);

    interface CountRow {
        UUID getFeedbackId();

        String getState();

        long getTotal();

        long getBodies();
    }

    @Query(value = """
        SELECT c.conversation_turn_id AS turn, c.conversation_entry_id AS entry FROM feedback_copy c
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[])) AND c.kind = 'CHAT_TURN'
          AND (c.conversation_turn_id IS NOT NULL OR c.conversation_entry_id IS NOT NULL)
        """, nativeQuery = true)
    List<ChatCopy> chatCopiesOf(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);
    /**
     * Locks the copies of these feedback without waiting, and returns the feedback with a copy that another transaction
     * holds. Until the caller commits, no other transaction can add a thread to a locked copy.
     */
    @Query(value = """
        WITH locked AS (
          SELECT c.id FROM feedback_copy c
          WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[]))
          ORDER BY c.id FOR UPDATE SKIP LOCKED)
        SELECT DISTINCT c.feedback_id FROM feedback_copy c
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[]))
          AND c.id NOT IN (SELECT id FROM locked)
        """, nativeQuery = true)
    List<UUID> lockCopiesAndFindHeld(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);

    /**
     * Locks the threads that the copies of these feedback start, without waiting, and returns the feedback with a thread
     * that another transaction holds. Call it after {@link #lockCopiesAndFindHeld}, as a statement of its own: only then
     * does it see every thread that was added before the copies were locked.
     */
    @Query(value = """
        WITH locked AS (
          SELECT t.id FROM feedback_thread_resolution t
          JOIN feedback_copy c ON c.id = t.copy_id AND c.workspace_id = t.workspace_id
          WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[]))
          FOR UPDATE OF t SKIP LOCKED)
        SELECT DISTINCT c.feedback_id FROM feedback_copy c
        JOIN feedback_thread_resolution t ON t.copy_id = c.id AND t.workspace_id = c.workspace_id
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[]))
          AND t.id NOT IN (SELECT id FROM locked)
        """, nativeQuery = true)
    List<UUID> lockThreadsAndFindHeld(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);

    String SUPPORT_OF_COPY = """
        (WITH traced AS (SELECT named.value -> 'basedOn' AS based_on
             FROM feedback f JOIN review r ON r.id = f.review_id AND r.workspace_id = f.workspace_id,
               jsonb_array_elements(r.checks -> 'feedbackComposition' -> (f.id::text) -> 'copies') named
            WHERE f.id = c.feedback_id AND f.workspace_id = c.workspace_id
              AND named.value ->> 'kind' = c.kind AND (named.value ->> 'position')::int = c.position)
         SELECT (based.value ->> 'resultId')::uuid AS result_id, (based.value ->> 'problemId')::uuid AS problem_id
           FROM traced, jsonb_array_elements(traced.based_on) based
         UNION ALL
         SELECT b.result_id, b.problem_id FROM text_source b
          WHERE b.workspace_id = c.workspace_id AND b.feedback_id = c.feedback_id
            AND NOT EXISTS (SELECT 1 FROM traced))
        """;

    /** The results that copy {@code c} rests on. */
    String RESULTS_OF_COPY = "(SELECT support.result_id FROM " + SUPPORT_OF_COPY + " support)";

    /** Whether copy {@code c} rests on a result marked incorrect. */
    String RESTS_ON_INCORRECT_RESULT = " " + """
        EXISTS (SELECT 1 FROM result_mark m
         WHERE m.workspace_id = c.workspace_id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL
           AND m.result_id IN\s""" + RESULTS_OF_COPY + ")";

    /** The copies of these pieces of feedback that rest on a result marked incorrect. */
    @Query(
            value = "SELECT c.id FROM feedback_copy c"
                    + " WHERE c.workspace_id = :workspaceId AND c.feedback_id IN (:feedbackIds) AND"
                    + RESTS_ON_INCORRECT_RESULT,
            nativeQuery = true)
    Set<UUID> incorrectCopyIdsOf(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    @Query(
            value = "SELECT c.id FROM feedback_copy c WHERE c.workspace_id = :workspaceId"
                    + " AND c.feedback_id = :feedbackId AND c.removal_asked_at IS NOT NULL",
            nativeQuery = true)
    Set<UUID> removalAskedCopyIds(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /** Whether the developer asked to remove this copy, read again because the answer can commit while a send runs. */
    boolean existsByIdAndWorkspaceIdAndRemovalAskedAtIsNotNull(UUID id, long workspaceId);

    /**
     * The copies on the work of {@code itemIds} that rest on a problem of the {@code asked} feedback. A card on the
     * practice page also rests on results of earlier work, whose comments it does not reach.
     */
    String COPIES_ABOUT_A_CARD = """
            FROM feedback asked JOIN feedback own ON own.workspace_id = asked.workspace_id AND own.item_id IN (:itemIds)
            JOIN feedback_copy c ON c.feedback_id = own.id AND c.workspace_id = own.workspace_id JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
           WHERE asked.workspace_id = :workspaceId AND asked.id IN (:feedbackIds) AND own.person_account_id = :developerId
             AND own.destination = 'ON_WORK' AND c.kind <> 'CHAT_TURN'
             AND own.id IN (SELECT shared.feedback_id FROM text_source shared
               JOIN text_source card ON card.workspace_id = shared.workspace_id AND card.result_id = shared.result_id
              WHERE card.workspace_id = :workspaceId AND card.feedback_id = asked.id)
             AND EXISTS (SELECT 1 FROM text_source card JOIN\s""" + SUPPORT_OF_COPY + """
                support ON support.result_id = card.result_id
                  AND (support.problem_id IS NULL OR card.problem_id IS NULL OR support.problem_id = card.problem_id)
              WHERE card.workspace_id = c.workspace_id AND card.feedback_id = asked.id)
        """;

    /** An observed address in edited_ref counts only from the start of the edit, until a refusal clears that start. */
    String RECORDED_REFS = "cp.external_ref, CASE WHEN cp.observed_marker IS NULL OR cp.write_started_at IS NOT NULL"
            + " THEN cp.edited_ref END";

    /** Whether other feedback on the same work records this comment, as its own or as the one that its edit changes. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy c JOIN feedback other ON other.id=c.feedback_id AND other.workspace_id=c.workspace_id
          JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
          JOIN feedback own ON own.id=:feedbackId AND own.workspace_id=:workspaceId
          WHERE c.workspace_id=:workspaceId AND c.feedback_id<>own.id AND other.item_id=own.item_id
            AND :externalRef IN (""" + RECORDED_REFS + "))", nativeQuery = true)
    boolean otherFeedbackRecords(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("externalRef") String externalRef);

    /**
     * The copies that a removal asked from this one feedback is about: each comment that rests on one of its problems,
     * and each other copy of the same comment, such as a later edit. Before an edit starts, the copy that it replaces
     * names the comment. A restore observation alone does not link the cards.
     */
    String CARD_COMMENTS =
            """
        WITH about AS (
          SELECT asked.id AS card_id, c.id, own.item_id, COALESCE(""" + RECORDED_REFS + ", (" + """
              SELECT COALESCE(""" + RECORDED_REFS + """
              ) FROM feedback_copy edited
                JOIN LATERAL public.comment_receipts(edited.workspace_id,ARRAY[edited.id]) cp ON cp.owner_id=edited.feedback_id
               WHERE edited.workspace_id = own.workspace_id AND edited.feedback_id = own.replaces_id
                 AND edited.kind = c.kind AND edited.position = c.position
                 AND own.composition ->> 'editOf' = own.replaces_id::text)) AS comment
        """ + COPIES_ABOUT_A_CARD + """
        ), related AS (
          SELECT card_id, item_id, id FROM about
          UNION
          SELECT about.card_id, about.item_id, same.id FROM about
            JOIN feedback other ON other.workspace_id = :workspaceId AND other.item_id = about.item_id
              AND other.person_account_id = :developerId AND other.destination = 'ON_WORK'
            JOIN feedback_copy same ON same.workspace_id = other.workspace_id AND same.feedback_id = other.id
              JOIN LATERAL public.comment_receipts(same.workspace_id,ARRAY[same.id]) cp ON cp.owner_id=same.feedback_id
              AND about.comment IN (""" + RECORDED_REFS + """
              )
        )
        """;

    @Query(value = CARD_COMMENTS + "SELECT DISTINCT id FROM related", nativeQuery = true)
    Set<UUID> copyIdsAbout(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("feedbackIds") Collection<UUID> feedbackIds,
            @Param("itemIds") Collection<Long> itemIds);

    /**
     * The feedback among {@code feedbackIds} with a comment that a removal can take off the work, or keep from getting
     * there, with the work of the comment. The caller takes only the card's own work. A removal that ended for good is
     * not tried again.
     */
    @Query(value = CARD_COMMENTS + """
             SELECT DISTINCT related.card_id AS "feedbackId", related.item_id AS "itemId"
             FROM related JOIN feedback_copy c ON c.workspace_id = :workspaceId AND c.id = related.id
             JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
             WHERE NOT (cp.state='POSTED' AND cp.seen='GONE')
               AND (cp.state IN ('PLANNED','WRITE_STARTED')
               OR (cp.state IN ('POSTED','RETRACTED') AND (c.removal_asked_at IS NULL OR cp.readback = 'TRANSIENT'))
               OR (cp.state = 'POSTED' AND (cp.last_error IS NULL OR coalesce(cp.stop_reason,c.stop_reason) = 'WRITTEN_BY_ANOTHER_ACCOUNT')))
        """, nativeQuery = true)
    List<RemovableCopy> withRemovableCopy(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("feedbackIds") Collection<UUID> feedbackIds,
            @Param("itemIds") Collection<Long> itemIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
 UPDATE feedback_copy SET removal_asked_at=clock_timestamp(),
 stop_reason=(SELECT CASE
   WHEN cp.state='PLANNED' OR (cp.state='WITHHELD' AND feedback_copy.stop_reason='RESULT_MARKED_INCORRECT') THEN 'REACTED_DISAGREE'
   WHEN cp.state IN ('POSTED','RETRACTED') THEN NULL ELSE feedback_copy.stop_reason END
   FROM public.comment_receipts(:workspaceId,ARRAY[feedback_copy.id]) cp)
 WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id IN (:copyIds)
 AND removal_asked_at IS NULL AND kind <> 'CHAT_TURN'
 """, nativeQuery = true)
    int askRemoval(long workspaceId, UUID feedbackId, Collection<UUID> copyIds);

    /** Fires the export trigger for a finding that left the work. Its signed words stay unchanged. */
    @Modifying
    @Query(value = """
        UPDATE feedback_copy SET body=body
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind<>'CHAT_TURN'
        """, nativeQuery = true)
    void expireExport(long workspaceId, UUID feedbackId, UUID copyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE feedback_copy SET stop_reason=:reason WHERE workspace_id=:workspaceId AND id IN (:ids)",
            nativeQuery = true)
    void reason(long workspaceId, Collection<UUID> ids, @Nullable String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    "UPDATE feedback_copy SET kind='FILE_NOTE' WHERE workspace_id=:workspaceId AND id=:id AND kind='LINE_NOTE'",
            nativeQuery = true)
    void fileNote(long workspaceId, UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
 UPDATE feedback_copy SET chat_state='WITHHELD',stop_reason=:reason,chat_last_error=NULL
 WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND chat_state='PLANNED'
 AND (chat_write_started_at IS NULL OR chat_readback='ABSENT')
 """, nativeQuery = true)
    int withholdChat(long workspaceId, UUID feedbackId, @Nullable String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
 UPDATE feedback_copy SET chat_state='PLANNED',stop_reason=NULL,chat_last_error=NULL
 WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND chat_state='WITHHELD'
 AND stop_reason='RESULT_MARKED_INCORRECT' AND chat_write_started_at IS NULL AND conversation_turn_id IS NULL
 """, nativeQuery = true)
    int restoreChat(long workspaceId, UUID feedbackId);

    /** Whether an edit would change a comment that the developer asked to remove. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
          JOIN feedback edit ON edit.id=:feedbackId AND edit.workspace_id=:workspaceId
          WHERE c.workspace_id=:workspaceId AND cp.external_ref=:externalRef AND c.removal_asked_at IS NOT NULL
            AND f.item_id=edit.item_id AND f.person_account_id=edit.person_account_id)
        """, nativeQuery = true)
    boolean removalAskedOfComment(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("externalRef") String externalRef);

    List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(long workspaceId, UUID feedbackId);

    List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(
            long workspaceId, Collection<UUID> feedbackIds);

    List<FeedbackCopy> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    Optional<FeedbackCopy> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM FeedbackCopy c WHERE c.feedbackId = :feedbackId AND c.workspaceId ="
            + " :workspaceId ORDER BY c.id")
    List<FeedbackCopy> lockByFeedbackId(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.workspace_id = :workspaceId
         AND feedback_id = :feedbackId AND (coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL OR coalesce(cp.posted_at,c.chat_posted_at) IS NOT NULL
           OR cp.external_ref IS NOT NULL OR coalesce(cp.state,c.chat_state) IN ('WRITE_STARTED','POSTED','RETRACTED')))
        """, nativeQuery = true)
    boolean hasWriteFence(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * The stored write markers of other feedback's copies on these items. Only a restore check reads them: a marker
     * with one of their keys on the work is another feedback's copy, never this feedback's lost post.
     */
    @Query(value = """
        SELECT cp.write_marker FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
          JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
         WHERE c.workspace_id = :workspaceId AND f.item_id IN (:itemIds) AND c.feedback_id <> :feedbackId
           AND cp.write_marker IS NOT NULL
        """, nativeQuery = true)
    List<String> otherWriteMarkers(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("feedbackId") UUID feedbackId);

    /** The pieces among {@code feedbackIds} with a write fence: {@link #hasWriteFence} for many. */
    @Query(value = """
        SELECT DISTINCT feedback_id FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.workspace_id = :workspaceId
         AND feedback_id = ANY(CAST(:feedbackIds AS uuid[])) AND (coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL OR coalesce(cp.posted_at,c.chat_posted_at) IS NOT NULL
           OR cp.external_ref IS NOT NULL OR coalesce(cp.state,c.chat_state) IN ('WRITE_STARTED','POSTED','RETRACTED'))
        """, nativeQuery = true)
    List<UUID> writeFencedFeedbackIds(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);
    /**
     * When the running attempt of a Hephaestus turn of {@code developerId} started, or empty when the turn is not running
     * with that attempt. Shares the turn row, so a claim waits for an end that holds it and then sees the turn ended:
     * an ended attempt claims nothing.
     */
    @Query(value = """
        SELECT t.started_at FROM conversation_turn t
        JOIN conversation mc ON mc.id=t.conversation_id AND mc.workspace_id=t.workspace_id
        WHERE t.id=:turnId AND t.workspace_id=:workspaceId AND mc.account_id=:developerId
          AND t.status='RUNNING' AND t.attempt=:attempt AND t.started_at IS NOT NULL
        FOR SHARE OF t
        """, nativeQuery = true)
    Optional<Instant> runningAttemptStartedAt(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("turnId") UUID turnId,
            @Param("attempt") int attempt);

    /**
     * Claims the conversation copy for a Hephaestus turn. The database clock stamps the claim, as it stamps the start of the
     * turn's attempt, so a claim compares with the attempt that made it.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET chat_state='WRITE_STARTED',chat_write_started_at=now(),conversation_turn_id=:turnId,
          stop_reason='DELIVERY_UNCONFIRMED',chat_last_error=NULL,chat_readback='UNKNOWN'
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND chat_state='PLANNED' AND chat_write_started_at IS NULL AND chat_posted_at IS NULL
          AND conversation_turn_id IS NULL AND conversation_entry_id IS NULL AND body IS NULL AND chat_write_key IS NOT NULL
        """, nativeQuery = true)
    int claimConversation(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("turnId") UUID turnId);

    /**
     * The words a completed Hephaestus answer shows for one piece of feedback, by the database function
     * {@code conversation_receipt_words}: the one rule that the receipt guard on this table applies too. The answer is
     * the one home of these words; a receipt keeps none.
     */
    @Query(
            value = "SELECT conversation_receipt_words(:workspaceId, :feedbackId, :entryId, :turnId)",
            nativeQuery = true)
    Optional<String> completedConversationText(
            @Param("workspaceId") long workspaceId,
            @Param("turnId") UUID turnId,
            @Param("entryId") UUID entryId,
            @Param("feedbackId") UUID feedbackId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET chat_state='POSTED',chat_posted_at=:at,conversation_entry_id=:entryId,
          stop_reason=NULL,chat_last_error=NULL,chat_readback=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND conversation_turn_id=:turnId AND chat_write_started_at IS NOT NULL AND chat_posted_at IS NULL
          AND chat_state IN ('WRITE_STARTED','FAILED') AND body IS NULL
        """, nativeQuery = true)
    int recordConversationDelivered(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("turnId") UUID turnId,
            @Param("entryId") UUID entryId,
            @Param("at") Instant at);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET chat_state=:state,stop_reason=:reason,chat_last_error=:detail,chat_readback=:readback
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND conversation_turn_id=:turnId AND chat_write_started_at IS NOT NULL AND chat_posted_at IS NULL
          AND chat_state IN ('WRITE_STARTED','FAILED')
        """, nativeQuery = true)
    int recordConversationOutcome(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("turnId") UUID turnId,
            @Param("state") String state,
            @Param("reason") @Nullable String reason,
            @Param("readback") String readback,
            @Param("detail") @Nullable String detail);

    /**
     * The conversation copies a Hephaestus turn claimed from {@code since} to {@code until} that have no receipt yet,
     * each with the person its feedback is for. A receipt sets {@code chat_posted_at}, the chat_state FAILED, or for an
     * unconfirmed write its reason in {@code chat_last_error}.
     */
    @Query(value = """
        SELECT c.feedback_id AS feedbackId, c.id AS copyId, c.chat_write_started_at AS writeStartedAt,
          f.person_account_id AS personAccountId
        FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        WHERE c.workspace_id=:workspaceId AND c.conversation_turn_id=:turnId AND c.kind='CHAT_TURN'
          AND c.chat_posted_at IS NULL AND c.chat_state='WRITE_STARTED' AND c.chat_last_error IS NULL
          AND c.chat_write_started_at>=:since AND c.chat_write_started_at<=:until
        ORDER BY c.chat_write_started_at, c.id
        """, nativeQuery = true)
    List<UnsettledClaim> findUnsettledConversationClaims(
            @Param("workspaceId") long workspaceId,
            @Param("turnId") UUID turnId,
            @Param("since") Instant since,
            @Param("until") Instant until);

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy newer JOIN LATERAL public.comment_receipts(newer.workspace_id,ARRAY[newer.id]) later ON later.owner_id=newer.feedback_id JOIN feedback latest ON latest.id=newer.feedback_id AND latest.workspace_id=newer.workspace_id
          JOIN feedback original ON original.id=:feedbackId AND original.workspace_id=:workspaceId
          WHERE newer.workspace_id=:workspaceId AND newer.feedback_id<>original.id
            AND later.external_ref=:externalRef AND later.posted_at IS NOT NULL AND latest.item_id=original.item_id
            AND (latest.created_at>original.created_at OR (latest.created_at=original.created_at AND latest.id::text>original.id::text)))
        """, nativeQuery = true)
    boolean hasNewerSummaryReceipt(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("externalRef") String externalRef);

    /**
     * Of {@code copyIds}, the copies whose thread a resolve of Hephaestus may hold resolved, while people have not taken
     * it over. A reopen that waits leaves that resolve in effect until the reopen is confirmed.
     */
    @Query(value = """
        SELECT c.id FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
        JOIN feedback_thread_resolution t ON t.workspace_id = c.workspace_id AND t.item_id = f.item_id
          AND t.thread_ref = cp.thread_ref
        JOIN LATERAL public.thread_receipt(t.workspace_id,t.id) m ON true
        WHERE c.workspace_id = :workspaceId AND c.id IN (:copyIds) AND m.resolve_written
          AND t.stop_reason IS DISTINCT FROM 'HUMAN_CONTROLLED'
        """, nativeQuery = true)
    List<UUID> findResolvedByHephaestus(
            @Param("workspaceId") long workspaceId, @Param("copyIds") Collection<UUID> copyIds);

    /**
     * Of {@code copyIds}, the copies whose thread a resolve of Hephaestus may hold resolved where it never reopens: a
     * provider that cannot tell its own reopen from a person's. Any resolve that began counts, also one that was
     * withdrawn or whose confirmation failed, so a problem that came back is raised again rather than held back behind
     * a resolved thread. A thread that a person changed is theirs: its note counts as said, even after a stop.
     */
    @Query(value = """
        SELECT c.id FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
        JOIN feedback_thread_resolution t ON t.workspace_id = c.workspace_id AND t.item_id = f.item_id
          AND t.thread_ref = cp.thread_ref
        JOIN LATERAL public.thread_receipt(t.workspace_id,t.id) m ON true
        WHERE c.workspace_id = :workspaceId AND c.id IN (:copyIds) AND m.resolve_written AND m.reopens = false
          AND NOT EXISTS (SELECT 1 FROM feedback_copy h JOIN LATERAL public.comment_receipts(h.workspace_id,ARRAY[h.id]) other ON other.owner_id=h.feedback_id JOIN feedback hf ON hf.id = h.feedback_id
              AND hf.workspace_id = h.workspace_id
            WHERE h.workspace_id = t.workspace_id AND other.thread_ref = t.thread_ref AND hf.item_id = t.item_id
              AND hf.composition->>'humanControlled' = 'true')
        """, nativeQuery = true)
    List<UUID> findClosedAsFixed(@Param("workspaceId") long workspaceId, @Param("copyIds") Collection<UUID> copyIds);
}
