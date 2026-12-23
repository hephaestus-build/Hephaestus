package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.delivery.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface FeedbackCopyRepository extends JpaRepository<FeedbackCopy, UUID> {

    /** The copies that staff read, by state: {@link StaffStopReasons#hidesCopy} in JPQL. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository$CopyCount(
            c.feedbackId, c.state, COUNT(c), COUNT(c.body))
        FROM FeedbackCopy c WHERE c.workspaceId = :workspaceId AND c.feedbackId IN :feedbackIds
          AND NOT EXISTS (SELECT 1 FROM Feedback f WHERE f.workspaceId = c.workspaceId AND f.id = c.feedbackId AND (
              (f.destination = de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination.ON_WORK
                  AND f.stopReason IN :privateReasons)
              OR (c.stopReason IN :privateReasons AND (f.stopReason IS NULL OR f.stopReason NOT IN :privateReasons))))
        GROUP BY c.feedbackId, c.state
        """)
    List<CopyCount> copyCounts(long workspaceId, Collection<UUID> feedbackIds, Set<FeedbackStopReason> privateReasons);

    /** A conversation copy of feedback: the turn that claimed it and the answer that a receipt bound, where known. */
    interface ChatCopy {
        @Nullable
        UUID getTurn();

        @Nullable
        UUID getEntry();
    }

    @Query(value = """
        SELECT c.conversation_turn_id AS turn, c.conversation_entry_id AS entry FROM feedback_copy c
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[])) AND c.kind = 'CHAT_TURN'
          AND (c.conversation_turn_id IS NOT NULL OR c.conversation_entry_id IS NOT NULL)
        """, nativeQuery = true)
    List<ChatCopy> chatCopiesOf(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);

    record CopyCount(UUID feedbackId, FeedbackCopyState state, long count, long bodyCount) {}

    /**
     * Locks the copies of these feedback without waiting, and returns the feedback with a copy that another transaction
     * holds. Until the caller commits, no other transaction can add a thread to a locked copy.
     */
    @Query(value = """
        WITH locked AS (
          SELECT c.id FROM feedback_copy c
          WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[]))
          FOR UPDATE SKIP LOCKED)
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

    /**
     * Whether copy {@code c} may still be written: {@link FeedbackCopyCleanupCustody#requireAcknowledged} in SQL. A
     * settled conversation copy is resolved, as a posted one is (#5449). So is an edit that names its comment.
     */
    String UNRESOLVED = " " + """
        (c.posted_at IS NULL AND c.edited_ref IS NULL
         AND (c.write_started_at IS NOT NULL OR c.state = 'WRITE_STARTED')
         AND NOT (c.state IN ('FAILED','WITHHELD') AND c.readback IS NOT DISTINCT FROM 'ABSENT')
         AND NOT (c.kind = 'CHAT_TURN' AND c.last_error IS NOT NULL))
        """;

    /**
     * Whether copy {@code c} rests on a result marked incorrect. The composition trace names each copy's exact support.
     * A copy that it does not name rests on every basis of its feedback.
     */
    String RESTS_ON_INCORRECT_RESULT = " " + """
        EXISTS (SELECT 1 FROM result_mark m
         WHERE m.workspace_id = c.workspace_id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL
           AND m.result_id IN (
             SELECT (based.value ->> 'resultId')::uuid
               FROM feedback f JOIN review r ON r.id = f.review_id AND r.workspace_id = f.workspace_id,
                 jsonb_array_elements(r.checks -> 'feedbackComposition' -> (f.id::text) -> 'copies') traced,
                 jsonb_array_elements(traced.value -> 'basedOn') based
              WHERE f.id = c.feedback_id AND f.workspace_id = c.workspace_id
                AND traced.value ->> 'kind' = c.kind AND (traced.value ->> 'position')::int = c.position
             UNION ALL
             SELECT b.result_id FROM feedback_basis b
              WHERE b.workspace_id = c.workspace_id AND b.feedback_id = c.feedback_id
                AND NOT EXISTS (SELECT 1
                  FROM feedback f JOIN review r ON r.id = f.review_id AND r.workspace_id = f.workspace_id,
                    jsonb_array_elements(r.checks -> 'feedbackComposition' -> (f.id::text) -> 'copies') traced
                 WHERE f.id = c.feedback_id AND f.workspace_id = c.workspace_id
                   AND traced.value ->> 'kind' = c.kind AND (traced.value ->> 'position')::int = c.position)))
        """;

    /** The copies of these pieces of feedback that rest on a result marked incorrect. */
    @Query(
            value = "SELECT c.id FROM feedback_copy c"
                    + " WHERE c.workspace_id = :workspaceId AND c.feedback_id IN (:feedbackIds) AND"
                    + RESTS_ON_INCORRECT_RESULT,
            nativeQuery = true)
    Set<UUID> incorrectCopyIdsOf(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    default Set<UUID> incorrectCopyIds(long workspaceId, UUID feedbackId) {
        return incorrectCopyIdsOf(workspaceId, List.of(feedbackId));
    }

    List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(long workspaceId, UUID feedbackId);

    List<FeedbackCopy> findByWorkspaceIdAndFeedbackIdInOrderByPositionAsc(
            long workspaceId, Collection<UUID> feedbackIds);

    Optional<FeedbackCopy> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM FeedbackCopy c WHERE c.feedbackId = :feedbackId AND c.workspaceId ="
            + " :workspaceId ORDER BY c.id")
    List<FeedbackCopy> lockByFeedbackId(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy WHERE workspace_id = :workspaceId
         AND feedback_id = :feedbackId AND (write_started_at IS NOT NULL OR posted_at IS NOT NULL
           OR external_ref IS NOT NULL OR state IN ('WRITE_STARTED','POSTED','RETRACTED')))
        """, nativeQuery = true)
    boolean hasWriteFence(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * The stored write markers of other feedback's copies on these items. Only a restore check reads them: a marker
     * with one of their keys on the work is another feedback's copy, never this feedback's lost post.
     */
    @Query(value = """
        SELECT c.write_marker FROM feedback_copy c
          JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
         WHERE c.workspace_id = :workspaceId AND f.item_id IN (:itemIds) AND c.feedback_id <> :feedbackId
           AND c.write_marker IS NOT NULL
        """, nativeQuery = true)
    List<String> otherWriteMarkers(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("feedbackId") UUID feedbackId);

    /** The pieces among {@code feedbackIds} with a write fence: {@link #hasWriteFence} for many. */
    @Query(value = """
        SELECT DISTINCT feedback_id FROM feedback_copy WHERE workspace_id = :workspaceId
         AND feedback_id IN (:feedbackIds) AND (write_started_at IS NOT NULL OR posted_at IS NOT NULL
           OR external_ref IS NOT NULL OR state IN ('WRITE_STARTED','POSTED','RETRACTED'))
        """, nativeQuery = true)
    List<UUID> writeFencedFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    /**
     * Starts the write of a planned copy. An edit names the comment that it changes; a new comment has no place until
     * its receipt, so it clears the place of an earlier edit.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state = 'WRITE_STARTED', write_started_at = COALESCE(write_started_at,:startedAt), stop_reason='DELIVERY_UNCONFIRMED',last_error=NULL,readback='UNKNOWN',
               edited_ref = CAST(:editedRef AS text), edited_url = CAST(:editedUrl AS text)
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
           AND external_ref IS NULL AND posted_at IS NULL AND write_key IS NOT NULL
        """, nativeQuery = true)
    int beginWrite(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("startedAt") Instant startedAt,
            @Param("editedRef") @Nullable String editedRef,
            @Param("editedUrl") @Nullable String editedUrl);

    /** Names the comment of a started edit that has no place yet, as {@link #beginWrite} does from the start. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET edited_ref = :editedRef, edited_url = CAST(:editedUrl AS text)
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'WRITE_STARTED' AND edited_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int nameEditedComment(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("editedRef") String editedRef,
            @Param("editedUrl") @Nullable String editedUrl);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state = 'POSTED', posted_at = :postedAt,
            external_ref = :externalRef, external_url = :externalUrl, kind = :kind, thread_ref = :threadRef,
            stop_reason = NULL, last_error = NULL, readback=NULL
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'WRITE_STARTED' AND write_started_at IS NOT NULL
           AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int confirmPosted(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("postedAt") Instant postedAt,
            @Param("externalRef") @Nullable String externalRef,
            @Param("externalUrl") @Nullable String externalUrl,
            @Param("kind") String kind,
            @Param("threadRef") @Nullable String threadRef);

    /** Records a published on-work part that a restore check proved by its marker. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='POSTED',posted_at=:observedAt,external_ref=:#{#marker.nativeRef()},
          thread_ref=COALESCE(thread_ref,:#{#marker.threadRef()}),
          kind=CASE WHEN kind='LINE_NOTE' AND :#{#marker.noteForm()?.name() == 'FILE'} THEN 'FILE_NOTE' ELSE kind END,
          stop_reason=NULL,last_error=NULL,readback=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId
          AND kind IN ('SUMMARY','LINE_NOTE','FILE_NOTE') AND state IN ('PLANNED','WRITE_STARTED')
          AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int recoverPosted(
            long workspaceId, UUID feedbackId, UUID copyId, DeliveryMarkers.Marker marker, Instant observedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state = 'FAILED', stop_reason = NULL, last_error = :error, readback='ABSENT'
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int recordAbsent(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("error") String error);

    /**
     * Records a send time for started copies that have none: an earlier release sent their writes without recording
     * one. Readback then waits a full settle time from now before it proves them absent.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET write_sent_at = :at
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND state = 'WRITE_STARTED'
           AND write_sent_at IS NULL AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int recordUnrecordedWriteSent(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId, @Param("at") Instant at);

    /** Records that a provider write of a feedback's started copies is being sent now. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET write_sent_at = :at
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int recordWriteSent(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId, @Param("at") Instant at);

    /** Plans a started copy again after the provider refused its write, so the next attempt writes it. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state = 'PLANNED', stop_reason = NULL, last_error = NULL, readback = 'ABSENT'
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int planRefused(
            @Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId, @Param("copyId") UUID copyId);

    /** Withholds a started copy that the provider proved was never created. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state = 'WITHHELD', stop_reason = :reason, last_error = NULL, readback = 'ABSENT'
         WHERE workspace_id = :workspaceId AND feedback_id = :feedbackId AND id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
        """, nativeQuery = true)
    int withholdAbsent(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("reason") String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='WITHHELD',stop_reason=:reason,last_error=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
        """, nativeQuery = true)
    int withholdPlanned(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("reason") @Nullable String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
          UPDATE feedback_copy c SET state='WITHHELD',stop_reason='RESULT_MARKED_INCORRECT',last_error=NULL
          WHERE c.workspace_id=:workspaceId AND c.feedback_id=:feedbackId AND c.state='PLANNED'
            AND (c.write_started_at IS NULL OR c.readback='ABSENT') AND\
          """ + RESTS_ON_INCORRECT_RESULT, nativeQuery = true)
    int withholdIncorrect(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /** Restores the unsent copies that a mark withheld. A copy that still rests on another mark stays withheld. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
          UPDATE feedback_copy c SET state='PLANNED',stop_reason=NULL,last_error=NULL
          WHERE c.workspace_id=:workspaceId AND c.feedback_id=:feedbackId AND c.state='WITHHELD'
            AND c.stop_reason='RESULT_MARKED_INCORRECT' AND (c.write_started_at IS NULL OR c.readback='ABSENT')
            AND c.posted_at IS NULL AND c.external_ref IS NULL AND c.conversation_turn_id IS NULL AND NOT\
          """ + RESTS_ON_INCORRECT_RESULT, nativeQuery = true)
    int restoreUnsent(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * Plans again the copies that missed their deadline before their first write, for the person's confirmation to post
     * them (ADR 0122 decision 9). {@link #withholdIncorrect} follows, so a copy that rests on a result marked
     * incorrect stays withheld for the mark, and the removal of the mark restores it.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
          UPDATE feedback_copy c SET state='PLANNED',stop_reason=NULL,last_error=NULL
          WHERE c.workspace_id=:workspaceId AND c.feedback_id=:feedbackId AND c.state='WITHHELD'
            AND c.stop_reason='DEADLINE_PASSED' AND c.write_started_at IS NULL
            AND c.posted_at IS NULL AND c.external_ref IS NULL
          """, nativeQuery = true)
    int planMissed(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='PLANNED',last_error=NULL WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId
          AND state='FAILED' AND external_ref IS NULL AND posted_at IS NULL
          AND (write_started_at IS NULL OR readback = 'ABSENT')
        """, nativeQuery = true)
    int retryAbsent(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /** A refusal says nothing about a previous provider write. Preserve its error and readback. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET stop_reason=:reason
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND state='RETRACTED'
          AND kind <> 'CHAT_TURN'
        """, nativeQuery = true)
    void refuseRestore(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("reason") String reason);

    /** Another account's copy keeps its error only until the next request, which can find the earlier account back. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET stop_reason=NULL,
          last_error=CASE WHEN stop_reason='WRITTEN_BY_ANOTHER_ACCOUNT' THEN NULL ELSE last_error END
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND state IN ('POSTED','RETRACTED')
          AND kind <> 'CHAT_TURN' AND stop_reason IS NOT NULL
        """, nativeQuery = true)
    void requestRestore(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * Records a provider send's error on a copy. A conversation copy gets {@code last_error} only from its receipt: a
     * person's erasure reads it as the mark that a receipt settled the claim (#5440).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET last_error=:error,stop_reason=:reason,readback=:readback
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind <> 'CHAT_TURN'
        """, nativeQuery = true)
    int recordError(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("reason") @Nullable String reason,
            @Param("readback") @Nullable String readback,
            @Param("error") @Nullable String error);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state=:state,last_error=NULL,stop_reason=NULL,readback=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId
          AND state IN ('POSTED','RETRACTED') AND posted_at IS NOT NULL
        """, nativeQuery = true)
    int confirmCorrection(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("state") String state);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='WITHHELD',stop_reason=:reason,last_error=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId
          AND id=:copyId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
        """, nativeQuery = true)
    int withholdCopy(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("reason") String reason);

    /** Withholds a copy that no provider holds: never written, or proven absent, also once it failed. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='WITHHELD',stop_reason=:reason WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId
          AND id=:copyId AND state IN ('PLANNED','FAILED') AND external_ref IS NULL AND posted_at IS NULL
          AND (write_started_at IS NULL OR readback = 'ABSENT')
        """, nativeQuery = true)
    int withholdUnwritten(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyId") UUID copyId,
            @Param("reason") String reason);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET last_error=:detail
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id IN (:copyIds) AND state='PLANNED'
        """, nativeQuery = true)
    int recordPlannedError(
            @Param("workspaceId") long workspaceId,
            @Param("feedbackId") UUID feedbackId,
            @Param("copyIds") Collection<UUID> copyIds,
            @Param("detail") @Nullable String detail);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback_copy SET state='FAILED',readback='ABSENT',
            last_error=COALESCE(last_error,'No provider request was admitted.')
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
        """, nativeQuery = true)
    int failUnstarted(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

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
        UPDATE feedback_copy SET state='WRITE_STARTED',write_started_at=now(),conversation_turn_id=:turnId,
          stop_reason='DELIVERY_UNCONFIRMED',last_error=NULL,readback='UNKNOWN'
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND state='PLANNED' AND write_started_at IS NULL AND posted_at IS NULL AND external_ref IS NULL
          AND conversation_turn_id IS NULL AND conversation_entry_id IS NULL AND body IS NULL AND write_key IS NOT NULL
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
        UPDATE feedback_copy SET state='POSTED',posted_at=:at,conversation_entry_id=:entryId,
          stop_reason=NULL,last_error=NULL,readback=NULL
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND conversation_turn_id=:turnId AND write_started_at IS NOT NULL AND posted_at IS NULL
          AND state IN ('WRITE_STARTED','FAILED') AND body IS NULL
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
        UPDATE feedback_copy SET state=:state,stop_reason=:reason,last_error=:detail,readback=:readback
        WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND id=:copyId AND kind='CHAT_TURN'
          AND conversation_turn_id=:turnId AND write_started_at IS NOT NULL AND posted_at IS NULL
          AND state IN ('WRITE_STARTED','FAILED')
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
     * each with the person its feedback is for. A receipt sets {@code posted_at}, the state FAILED, or for an
     * unconfirmed write its reason in {@code last_error}.
     */
    @Query(value = """
        SELECT c.feedback_id AS feedbackId, c.id AS copyId, c.write_started_at AS writeStartedAt,
          f.person_account_id AS personAccountId
        FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        WHERE c.workspace_id=:workspaceId AND c.conversation_turn_id=:turnId AND c.kind='CHAT_TURN'
          AND c.posted_at IS NULL AND c.state='WRITE_STARTED' AND c.last_error IS NULL
          AND c.write_started_at>=:since AND c.write_started_at<=:until
        ORDER BY c.write_started_at, c.id
        """, nativeQuery = true)
    List<UnsettledClaim> findUnsettledConversationClaims(
            @Param("workspaceId") long workspaceId,
            @Param("turnId") UUID turnId,
            @Param("since") Instant since,
            @Param("until") Instant until);

    /** One row of {@link #findUnsettledConversationClaims}. */
    interface UnsettledClaim {
        UUID getFeedbackId();

        UUID getCopyId();

        Instant getWriteStartedAt();

        long getPersonAccountId();
    }

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback_copy newer JOIN feedback latest ON latest.id=newer.feedback_id AND latest.workspace_id=newer.workspace_id
          JOIN feedback original ON original.id=:feedbackId AND original.workspace_id=:workspaceId
          WHERE newer.workspace_id=:workspaceId AND newer.feedback_id<>original.id
            AND newer.external_ref=:externalRef AND newer.posted_at IS NOT NULL AND latest.item_id=original.item_id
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
        SELECT c.id FROM feedback_copy c
        JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
        JOIN feedback_thread_resolution t ON t.workspace_id = c.workspace_id AND t.item_id = f.item_id
          AND t.thread_ref = c.thread_ref
        WHERE c.workspace_id = :workspaceId AND c.id IN (:copyIds) AND t.resolve_written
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
        SELECT c.id FROM feedback_copy c
        JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
        JOIN feedback_thread_resolution t ON t.workspace_id = c.workspace_id AND t.item_id = f.item_id
          AND t.thread_ref = c.thread_ref
        WHERE c.workspace_id = :workspaceId AND c.id IN (:copyIds) AND t.resolve_written AND t.reopens = false
          AND NOT EXISTS (SELECT 1 FROM feedback_copy h JOIN feedback hf ON hf.id = h.feedback_id
              AND hf.workspace_id = h.workspace_id
            WHERE h.workspace_id = t.workspace_id AND h.thread_ref = t.thread_ref AND hf.item_id = t.item_id
              AND hf.composition->>'humanControlled' = 'true')
        """, nativeQuery = true)
    List<UUID> findClosedAsFixed(@Param("workspaceId") long workspaceId, @Param("copyIds") Collection<UUID> copyIds);
}
