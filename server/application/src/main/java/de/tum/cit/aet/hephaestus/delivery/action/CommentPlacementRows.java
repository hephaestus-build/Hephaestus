package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

interface CommentPlacementRows extends Repository<CommentPlacement, CommentPlacement.Key> {
    @Query(value = "SELECT * FROM public.comment_receipts(:workspaceId, CAST(:ids AS uuid[]))", nativeQuery = true)
    List<CommentPlacement> receipts(long workspaceId, UUID[] ids);

    @Query(
            value =
                    "SELECT copy_id FROM comment_placement WHERE workspace_id=:workspaceId AND copy_id=ANY(CAST(:ids AS uuid[])) ORDER BY copy_id FOR UPDATE",
            nativeQuery = true)
    List<UUID> hold(long workspaceId, UUID[] ids);

    @Query(
            value =
                    "DELETE FROM comment_placement WHERE workspace_id=:workspaceId AND copy_id=ANY(CAST(:ids AS uuid[])) RETURNING copy_id",
            nativeQuery = true)
    List<UUID> erase(long workspaceId, UUID[] ids);

    @Modifying(flushAutomatically = true)
    @Query(value = """
 INSERT INTO comment_placement (workspace_id,copy_id,owner_id,wanted,seen,state,readback,last_error,stop_reason,write_started_at,write_sent_at,write_key,write_marker,external_ref,external_url,thread_ref,edited_ref,edited_url,observed_key,observed_marker,posted_at)
 VALUES (:#{#r.workspaceId()},:#{#r.copyId()},:#{#r.ownerId()},:#{#r.wanted()},:#{#r.seen()},:#{#r.state()},:#{#r.readback()},:#{#r.lastError()},:#{#r.stopReason()},:#{#r.writeStartedAt()},:#{#r.writeSentAt()},:#{#r.writeKey()},:#{#r.writeMarker()},:#{#r.externalRef()},:#{#r.externalUrl()},:#{#r.threadRef()},:#{#r.editedRef()},:#{#r.editedUrl()},:#{#r.observedKey()},:#{#r.observedMarker()},:#{#r.postedAt()})
 """, nativeQuery = true)
    void insert(CommentPlacements.Receipt r);

    @Modifying
    @Query(
            value =
                    "UPDATE comment_placement SET write_marker=:marker WHERE workspace_id=:workspaceId AND copy_id=:id AND state='PLANNED'",
            nativeQuery = true)
    int mark(long workspaceId, UUID id, String marker);

    @Modifying
    @Query(value = """
 UPDATE comment_placement SET observed_marker=:marker,observed_key=:key,edited_ref=:#{#location.ref()},edited_url=:#{#location.url()},
 thread_ref=:#{#location.thread()},seen='PRESENT'
 WHERE workspace_id=:workspaceId AND copy_id=:id AND state='PLANNED' AND external_ref IS NULL
 """, nativeQuery = true)
    int locate(long workspaceId, UUID id, CommentPlacements.Location location, String marker, String key);

    String LOCATED =
            "(observed_marker IS NOT NULL AND edited_ref IS NOT NULL AND external_ref IS NULL AND seen <> 'GONE')";

    String REMOVAL_REQUESTED = "copy_id=ANY(CAST(:removed AS uuid[]))";

    // A new removal supersedes an edit error. Recomputing the same wish must retain a removal error.
    @Modifying
    @Query(value = """
 UPDATE comment_placement SET wanted=CASE WHEN\s""" + REMOVAL_REQUESTED + """
 THEN 'GONE' ELSE 'PRESENT' END,
 last_error=CASE WHEN wanted <> 'GONE' AND\s""" + REMOVAL_REQUESTED + " AND " + LOCATED + """
 THEN NULL ELSE last_error END
 WHERE workspace_id=:workspaceId AND owner_id=:ownerId
 """, nativeQuery = true)
    void wish(long workspaceId, UUID ownerId, UUID[] removed);

    @Modifying
    @Query(value = """
 UPDATE comment_placement SET wanted=CASE WHEN\s""" + REMOVAL_REQUESTED + """
 THEN 'GONE' ELSE 'PRESENT' END, stop_reason=CASE WHEN state IN ('PLANNED','POSTED','RETRACTED') THEN NULL ELSE stop_reason END,
 last_error=CASE WHEN state IN ('PLANNED','POSTED','RETRACTED') OR\s""" + LOCATED + """
 THEN NULL ELSE last_error END,
 readback=CASE WHEN state='RETRACTED' THEN 'TRANSIENT' ELSE readback END,
 seen=CASE WHEN state='RETRACTED' THEN 'UNKNOWN' ELSE seen END,
 state=CASE WHEN state='PLANNED' THEN 'WITHHELD' ELSE state END
 WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id IN (:ids)
 """, nativeQuery = true)
    void remove(long workspaceId, UUID ownerId, Collection<UUID> ids, UUID[] removed);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen='UNKNOWN', readback = CASE WHEN state = 'RETRACTED' THEN 'TRANSIENT' ELSE readback END,
          last_error = NULL, stop_reason = NULL
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId
          AND copy_id = :copyId AND state IN ('POSTED','RETRACTED')
""", nativeQuery = true)
    int oweRemoval(long workspaceId, UUID ownerId, UUID copyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen='UNKNOWN', state = 'WRITE_STARTED', write_started_at = :startedAt, stop_reason='DELIVERY_UNCONFIRMED',last_error=NULL,readback='UNKNOWN',
               edited_ref = coalesce(CAST(:editedRef AS text),edited_ref), edited_url = coalesce(CAST(:editedUrl AS text),edited_url)
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'PLANNED' AND write_started_at IS NULL
           AND external_ref IS NULL AND posted_at IS NULL AND write_key IS NOT NULL
           AND (observed_marker IS NULL OR edited_ref IS NOT NULL OR CAST(:editedRef AS text) IS NULL)
""", nativeQuery = true)
    int beginWrite(
            long workspaceId,
            UUID ownerId,
            UUID copyId,
            Instant startedAt,
            @Nullable String editedRef,
            @Nullable String editedUrl);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET edited_ref = :editedRef, edited_url = CAST(:editedUrl AS text)
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND edited_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int nameEditedComment(long workspaceId, UUID ownerId, UUID copyId, String editedRef, @Nullable String editedUrl);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen=CASE WHEN seen='GONE' AND edited_ref=:#{#location.ref()} THEN 'GONE' ELSE 'PRESENT' END,
            state = 'POSTED', posted_at = :postedAt,
            external_ref = :#{#location.ref()}, external_url = :#{#location.url()}, thread_ref = coalesce(thread_ref,:#{#location.thread()}),
            stop_reason = NULL, last_error = NULL, readback=NULL
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND write_started_at IS NOT NULL
           AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int confirmPosted(
            long workspaceId, UUID ownerId, UUID copyId, Instant postedAt, CommentPlacements.Location location);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='POSTED',seen=CASE WHEN seen='GONE' AND edited_ref=:#{#marker.nativeRef()} THEN 'GONE' ELSE 'PRESENT' END,posted_at=:observedAt,external_ref=:#{#marker.nativeRef()},
          thread_ref=COALESCE(thread_ref,:#{#marker.threadRef()}),stop_reason=NULL,last_error=NULL,readback=NULL
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id=:copyId
          AND state IN ('PLANNED','WRITE_STARTED') AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int recoverPosted(long workspaceId, UUID ownerId, UUID copyId, DeliveryMarkers.Marker marker, Instant observedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen='UNKNOWN', state = 'FAILED', stop_reason = NULL, last_error = :error, readback='ABSENT'
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int recordAbsent(long workspaceId, UUID ownerId, UUID copyId, String error);

    // A confirmed deletion keeps the observed marker but releases its address. Refusing a later write
    // restores that observation, never the address of the deleted comment.
    String SEEN_BEFORE_WRITE =
            "CASE WHEN observed_marker IS NULL THEN 'NOTHING' WHEN edited_ref IS NULL THEN 'GONE' ELSE 'PRESENT' END,";

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen=""" + SEEN_BEFORE_WRITE + """
            state='FAILED',stop_reason=NULL,last_error=:error,write_started_at=NULL,write_sent_at=NULL,readback='ABSENT'
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int recordNotWritten(long workspaceId, UUID ownerId, UUID copyId, String error);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET write_sent_at = :at
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND state = 'WRITE_STARTED'
           AND write_sent_at IS NULL AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int recordUnrecordedWriteSent(long workspaceId, UUID ownerId, Instant at);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET write_sent_at = :at
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int recordWriteSent(long workspaceId, UUID ownerId, Instant at);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen=""" + SEEN_BEFORE_WRITE + """
            state = CASE WHEN :removed THEN 'WITHHELD' ELSE 'PLANNED' END,
            stop_reason = NULL,
            last_error = NULL,
         write_started_at=NULL,write_sent_at=NULL,readback='ABSENT'
         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int planRefused(long workspaceId, UUID ownerId, UUID copyId, boolean removed);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen=""" + SEEN_BEFORE_WRITE + """
            state='WITHHELD',stop_reason=NULL,last_error=NULL,write_started_at=NULL,write_sent_at=NULL,readback='ABSENT'

         WHERE workspace_id = :workspaceId AND owner_id = :ownerId AND copy_id = :copyId
           AND state = 'WRITE_STARTED' AND external_ref IS NULL AND posted_at IS NULL
""", nativeQuery = true)
    int withholdNotWritten(long workspaceId, UUID ownerId, UUID copyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='WITHHELD',stop_reason=NULL,last_error=NULL
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
""", nativeQuery = true)
    int withholdPlanned(long workspaceId, UUID ownerId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='PLANNED',last_error=NULL WHERE workspace_id=:workspaceId AND owner_id=:ownerId
          AND state='FAILED' AND external_ref IS NULL AND posted_at IS NULL AND NOT (copy_id=ANY(CAST(:removed AS uuid[])))
          AND write_started_at IS NULL
""", nativeQuery = true)
    int retryNotWritten(long workspaceId, UUID ownerId, UUID[] removed);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET last_error=NULL,
          stop_reason=CASE WHEN state IN ('POSTED','RETRACTED') THEN NULL ELSE stop_reason END
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id IN (:copyIds)
          AND (state IN ('POSTED','RETRACTED') OR (wanted='GONE' AND\s""" + LOCATED + """
          ))
""", nativeQuery = true)
    void askCorrectionAgain(long workspaceId, UUID ownerId, Collection<UUID> copyIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET stop_reason=NULL,
          last_error=CASE WHEN stop_reason='WRITTEN_BY_ANOTHER_ACCOUNT' THEN NULL ELSE last_error END
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND state IN ('POSTED','RETRACTED') AND stop_reason IS NOT NULL
""", nativeQuery = true)
    void requestRestore(long workspaceId, UUID ownerId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET seen=CASE WHEN state IN ('POSTED','WRITE_STARTED') AND seen='GONE' THEN seen ELSE 'UNKNOWN' END, last_error=:error,stop_reason=:reason,readback=:readback
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id=:copyId
""", nativeQuery = true)
    int recordError(
            long workspaceId,
            UUID ownerId,
            UUID copyId,
            @Nullable String reason,
            @Nullable String readback,
            @Nullable String error);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state=CASE WHEN posted_at IS NULL THEN state ELSE :state END,
       edited_ref=CASE WHEN posted_at IS NOT NULL THEN edited_ref END,
       edited_url=CASE WHEN posted_at IS NOT NULL THEN edited_url END,
       thread_ref=CASE WHEN posted_at IS NOT NULL THEN thread_ref END,
       seen=CASE WHEN :state='RETRACTED' OR (state='POSTED' AND seen='GONE') THEN 'GONE' ELSE 'PRESENT' END,last_error=NULL,
       stop_reason=CASE WHEN state='WRITE_STARTED' THEN stop_reason END,
       readback=CASE WHEN state='WRITE_STARTED' THEN readback END
       WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id=:copyId
       AND ((state IN ('POSTED','RETRACTED') AND posted_at IS NOT NULL)
          OR (observed_marker IS NOT NULL AND edited_ref IS NOT NULL AND :state='RETRACTED'))
""", nativeQuery = true)
    int confirmCorrection(long workspaceId, UUID ownerId, UUID copyId, String state);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='WITHHELD',stop_reason=NULL,last_error=NULL
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId
          AND copy_id=:copyId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
""", nativeQuery = true)
    int withholdCopy(long workspaceId, UUID ownerId, UUID copyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='WITHHELD',stop_reason=NULL WHERE workspace_id=:workspaceId AND owner_id=:ownerId
          AND copy_id=:copyId AND state IN ('PLANNED','FAILED') AND external_ref IS NULL AND posted_at IS NULL
          AND (write_started_at IS NULL OR readback = 'ABSENT')
""", nativeQuery = true)
    int withholdUnwritten(long workspaceId, UUID ownerId, UUID copyId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET last_error=:detail
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id IN (:copyIds) AND state='PLANNED'
""", nativeQuery = true)
    int recordPlannedError(long workspaceId, UUID ownerId, Collection<UUID> copyIds, @Nullable String detail);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
UPDATE comment_placement SET state='FAILED',readback='ABSENT',
            last_error=COALESCE(last_error,'No provider request was admitted.')
        WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND state='PLANNED' AND (write_started_at IS NULL OR readback = 'ABSENT')
          AND NOT (:keepDeleted AND observed_marker IS NOT NULL AND edited_ref IS NULL)
""", nativeQuery = true)
    int failUnstarted(long workspaceId, UUID ownerId, boolean keepDeleted);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
 UPDATE comment_placement SET state='PLANNED',stop_reason=NULL,last_error=NULL
 WHERE workspace_id=:workspaceId AND owner_id=:ownerId AND copy_id IN (:ids) AND state='WITHHELD'
    AND write_started_at IS NULL AND posted_at IS NULL AND external_ref IS NULL
 """, nativeQuery = true)
    int restoreUnsent(long workspaceId, UUID ownerId, Collection<UUID> ids);

    @Modifying
    @Query(value = """
        UPDATE comment_placement SET seen='GONE',
          readback=CASE WHEN state='WRITE_STARTED' THEN readback END,
          last_error=CASE WHEN state='WRITE_STARTED' THEN last_error END,
          stop_reason=CASE WHEN state='WRITE_STARTED' THEN stop_reason END
        WHERE workspace_id=:workspaceId AND copy_id=ANY(CAST(:ids AS uuid[]))
          AND (state IN ('POSTED','WRITE_STARTED') OR (state='RETRACTED' AND readback='TRANSIENT' AND wanted='GONE'))
          AND seen <> 'GONE'
          AND coalesce(external_ref,edited_ref) IN (:references)
        """, nativeQuery = true)
    int removed(long workspaceId, UUID[] ids, Collection<String> references);
}
