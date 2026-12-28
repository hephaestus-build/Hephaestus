package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface FeedbackQueryRepository extends Repository<Feedback, UUID> {
    @Query(
            value = "SELECT count(*) FROM feedback f WHERE f.workspace_id=:workspaceId "
                    + "AND f.delivered_at>=:since AND f.delivered_at<:until AND " + FeedbackAudience.READABLE,
            nativeQuery = true)
    long countSent(long workspaceId, Instant since, Instant until, String readableTeams, String endedReviews);

    /** The developer's open Not met results of the practice, of the no-setup lineage: each piece of work once. */
    @Query("""
        SELECT r FROM Result r
        WHERE r.workspaceId = :workspaceId AND r.developerId = :developerId
          AND r.practiceId = :practiceId AND r.endedAt IS NULL AND r.lineageSetupId IS NULL
          AND r.outcome = de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome.NOT_MET
          AND r.evidenceVersion =\s""" + EvidenceVersion.CAPTURED + """
          AND r.recordedAt > :since AND\s""" + TeamAudience.JPQL_RESULT + """
          AND NOT EXISTS (SELECT m.id FROM ResultMark m WHERE m.resultId = r.id
              AND m.workspaceId = r.workspaceId AND m.kind = :incorrect AND m.removedAt IS NULL)
        ORDER BY r.recordedAt DESC, r.id DESC
        """)
    List<Result> findPageSupport(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("practiceId") long practiceId,
            @Param("since") Instant since,
            @Param("incorrect") ResultMarkKind incorrect);

    String LOCATED = """
        WITH located AS (
          SELECT f.*,
            CASE f.destination
              WHEN 'PRACTICE_PAGE' THEN 'PRACTICE_PAGES'
              WHEN 'ON_WORK' THEN CASE WHEN f.item_tool IN ('GITHUB','GITLAB') THEN f.item_tool ELSE 'OTHER_WORK' END
            END AS location,
            (SELECT d.action='WITHDRAW' FROM (""" + FeedbackVisibilitySql.LATEST + """
            ) d) AS withdrawn,
            CASE WHEN f.stop_reason IN (""" + StaffStopReasons.NOT_SENT_AGAIN_SQL + """
            ) THEN 'NOT_SENT_AGAIN' ELSE f.stop_reason END AS shown_stop_reason
          FROM feedback f
          WHERE f.workspace_id=:workspaceId AND\s"""
            + FeedbackAudience.READABLE + """
        )
        """;
    /**
     * {@code :filter} is what {@link FeedbackListReadQuery} makes of a {@link FeedbackQueryFilter}. The filter by
     * practice sees only the sources that staff may read: a staff role grants no access to personal results (ADR 0125,
     * amendment of 6 December, item 5). A team's source is of the team whose feedback this reader may read.
     */
    String FILTERED = LOCATED + """
        , requested AS (SELECT CAST(:filter AS jsonb) AS q), filtered AS (
          SELECT f.* FROM located f CROSS JOIN requested
          WHERE (q->>'reviewId' IS NULL OR f.review_id=CAST(q->>'reviewId' AS uuid))
            AND (q->>'itemId' IS NULL OR f.item_id=CAST(q->>'itemId' AS bigint))
            AND (q->>'itemKind' IS NULL OR f.item_kind=q->>'itemKind')
            AND (q->>'destination' IS NULL OR q->'destination' @> to_jsonb(f.destination))
            AND (q->>'state' IS NULL OR q->'state' @> to_jsonb(f.state))
            AND (q->>'stopReason' IS NULL OR q->'stopReason' @> to_jsonb(f.shown_stop_reason))
            AND (q->>'location' IS NULL OR f.location=q->>'location')
            AND (q->>'withdrawn' IS NULL OR COALESCE(f.withdrawn,false)=CAST(q->>'withdrawn' AS boolean))
            AND (q->>'partlyDelivered' IS NULL OR (f.destination='ON_WORK' AND f.state IN ('FAILED','UNCONFIRMED')
              AND f.delivered_at IS NOT NULL)=CAST(q->>'partlyDelivered' AS boolean))
            AND (q->>'from' IS NULL OR f.created_at>=CAST(q->>'from' AS timestamptz))
            AND (q->>'to' IS NULL OR f.created_at<CAST(q->>'to' AS timestamptz))
            AND (q->>'practiceIds' IS NULL OR EXISTS (
              SELECT 1 FROM text_source b WHERE b.feedback_id=f.id AND b.workspace_id=f.workspace_id
                AND q->'practiceIds' @> to_jsonb(b.practice_id) AND b.review_audience IN ('OPERATIONAL','TEAM')
            ))
        )
        """;

    /**
     * The conversation that each piece's first posted chat copy was shown in, to the piece's own developer, and the
     * words that its answer shows for the piece, read from the answer ({@code conversation_receipt_words}) and never
     * from the copy: once the answer is redacted, they are none. {@code turnAt} is when the turn of that answer began.
     * A piece without such a copy is absent.
     */
    @Query(value = """
        SELECT DISTINCT ON (c.feedback_id) c.feedback_id AS "feedbackId",e.conversation_id AS "conversationId",
          conversation_receipt_words(c.workspace_id,c.feedback_id,c.conversation_entry_id,c.conversation_turn_id)
            AS "words",t.created_at AS "turnAt"
        FROM feedback_copy c
        JOIN conversation_entry e ON e.id=c.conversation_entry_id AND e.workspace_id=c.workspace_id
        LEFT JOIN conversation_turn t ON t.id=e.turn_id AND t.workspace_id=e.workspace_id
        JOIN conversation mc ON mc.id=e.conversation_id AND mc.workspace_id=e.workspace_id
        JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        WHERE c.workspace_id=:workspaceId AND c.feedback_id IN (:feedbackIds)
          AND c.kind='CHAT_TURN' AND c.chat_posted_at IS NOT NULL
          AND mc.account_id=f.person_account_id AND f.destination='CONVERSATION'
        ORDER BY c.feedback_id,c.position
        """, nativeQuery = true)
    List<FeedbackThread> threadIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    interface FeedbackThread {
        UUID getFeedbackId();

        UUID getConversationId();

        @Nullable
        String getWords();

        @Nullable
        Instant getTurnAt();
    }

    @Query(
            value = "SELECT feedback_content_digest(id) FROM feedback WHERE"
                    + " workspace_id=:workspaceId AND id=:feedbackId",
            nativeQuery = true)
    Optional<String> contentDigest(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @WorkspaceAgnostic("Computes a digest only from supplied piece hashes; reads no workspace table")
    @Query(value = """
        SELECT feedback_package_digest(ARRAY(
          SELECT value FROM jsonb_array_elements_text(CAST(:digests AS jsonb))
            WITH ORDINALITY AS pieces(value, position)
          ORDER BY position))
        """, nativeQuery = true)
    String orderedPackageDigest(@Param("digests") String pieceDigestsJson);

    @Query(value = FILTERED + """
        SELECT f.* FROM filtered f CROSS JOIN requested
        ORDER BY CASE WHEN q->>'sort'='OLDEST' THEN f.created_at END ASC,
          CASE WHEN q->>'sort'='OLDEST' THEN f.id END ASC,
          f.created_at DESC,f.id DESC
        """, nativeQuery = true)
    List<Feedback> page(
            @Param("workspaceId") long workspaceId,
            @Param("filter") String filter,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews,
            Pageable pageable);

    /** How many rows {@link #page} selects. Each row has one location, so the counts by location add up to them all. */
    default long countMatching(long workspaceId, String filter, String readableTeams, String endedReviews) {
        return counts(workspaceId, filter, true, readableTeams, endedReviews).stream()
                .mapToLong(CountRow::getCount)
                .sum();
    }

    @Query(value = FILTERED + """
        SELECT count(*) AS count,CASE WHEN :byLocation THEN location ELSE shown_stop_reason END AS reason
        FROM filtered WHERE :byLocation OR shown_stop_reason IS NOT NULL
        GROUP BY reason
        ORDER BY reason
        """, nativeQuery = true)
    List<CountRow> counts(
            @Param("workspaceId") long workspaceId,
            @Param("filter") String filter,
            @Param("byLocation") boolean byLocation,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    interface CountRow {
        String getReason();

        int getCount();
    }

    String PRIVATE_FEEDBACK_PERIOD = """
        f.workspace_id = :workspaceId AND f.destination IN ('PRACTICE_PAGE','CONVERSATION')
          AND f.created_at >= :from AND f.created_at < :to AND f.person_account_id IS NOT NULL
        """;

    @Query(value = """
        WITH people AS (
          SELECT stage, f.person_account_id, COUNT(*) FILTER (WHERE reached) AS pieces
          FROM feedback f
          CROSS JOIN LATERAL (VALUES
            ('PREPARED', true),
            ('SENT', f.delivered_at IS NOT NULL AND f.delivered_at < :to),
            ('WITHHELD', f.delivered_at IS NULL AND f.state IN ('WITHHELD','FAILED'))
          ) stages(stage, reached)
          WHERE\s""" + PRIVATE_FEEDBACK_PERIOD + """
          GROUP BY stage, f.person_account_id
        )
        SELECT stage, CAST(SUM(pieces) AS bigint) AS pieces,
               COUNT(*) FILTER (WHERE pieces > 0) AS recipients,
               COUNT(*) FILTER (WHERE pieces = 0) AS others
        FROM people
        GROUP BY stage
        """, nativeQuery = true)
    List<PrivateStage> privateFeedbackStages(
            @Param("workspaceId") long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    @Query(value = """
        WITH withheld AS (
          SELECT COALESCE(f.stop_reason, f.state) AS reason, f.person_account_id
          FROM feedback f
          WHERE\s""" + PRIVATE_FEEDBACK_PERIOD + """
            AND f.delivered_at IS NULL AND f.state IN ('WITHHELD','FAILED')
        )
        SELECT reason, COUNT(*) AS count, COUNT(DISTINCT person_account_id) AS recipients,
               (SELECT COUNT(DISTINCT person_account_id) FROM withheld) - COUNT(DISTINCT person_account_id) AS others
        FROM withheld
        GROUP BY reason
        ORDER BY count DESC, reason
        """, nativeQuery = true)
    List<PrivateReason> privateFeedbackReasons(
            @Param("workspaceId") long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    interface PrivateStage {
        String getStage();

        long getPieces();

        long getRecipients();

        long getOthers();
    }

    interface PrivateReason extends CountRow {
        long getRecipients();

        long getOthers();
    }

    String WORK_COMMENTS = LOCATED + """
        , comments AS (
          SELECT c.id AS copy_id, f.id AS feedback_id, f.review_id, f.item_id, f.location,
            CASE
              WHEN cp.seen = 'GONE' AND cp.posted_at IS NOT NULL THEN 'REMOVED'
              WHEN cp.state = 'RETRACTED' THEN 'REMOVED'
              WHEN COALESCE(f.withdrawn, false) AND cp.wanted = 'GONE' AND cp.seen <> 'GONE'
                AND (cp.posted_at IS NOT NULL OR cp.external_ref IS NOT NULL OR cp.edited_ref IS NOT NULL)
                AND (cp.last_error IS NOT NULL OR cp.stop_reason = 'WRITTEN_BY_ANOTHER_ACCOUNT') THEN 'REMOVAL_FAILED'
              WHEN f.state = 'UNCONFIRMED' AND cp.state IN ('WRITE_STARTED','FAILED') THEN 'UNCONFIRMED'
              WHEN cp.state = 'FAILED' THEN 'FAILED'
              WHEN cp.state = 'POSTED' AND cp.edited_ref IS NOT NULL THEN 'UPDATED'
              WHEN cp.state = 'POSTED' THEN 'POSTED'
              ELSE 'PENDING'
            END AS comment_state,
            cp.posted_at, COALESCE(cp.write_started_at, c.created_at) AS attempted_at,
            CASE WHEN COALESCE(f.withdrawn,false) AND c.removal_asked_at IS NOT NULL
                 THEN c.removal_asked_at
                 ELSE COALESCE(cp.write_started_at, c.created_at)
            END AS failed_at
          FROM located f JOIN feedback_copy c ON c.feedback_id = f.id AND c.workspace_id = f.workspace_id
          JOIN LATERAL public.comment_receipts(c.workspace_id, ARRAY[c.id]) cp ON cp.owner_id = f.id
          WHERE f.destination = 'ON_WORK' AND c.kind <> 'CHAT_TURN'
            AND (f.shown_stop_reason IS NULL OR f.shown_stop_reason <> 'NOT_SENT_AGAIN')
            AND NOT COALESCE(COALESCE(cp.stop_reason, c.stop_reason) IN (""" + StaffStopReasons.NOT_SENT_AGAIN_SQL + """
            ), false)
            AND cp.state IN ('POSTED','RETRACTED','FAILED','WRITE_STARTED')
        )
        """;

    String OPEN_COMMENT_FAILURE = "comment_state IN ('FAILED','UNCONFIRMED','REMOVAL_FAILED')";

    String COMMENT_FAILURE_REASON = "concat(location, '/', comment_state)";

    String POSTED_IN_WINDOW = """
        (CAST(:postedFrom AS timestamptz) IS NULL OR posted_at >= :postedFrom)
        AND (CAST(:postedTo AS timestamptz) IS NULL OR posted_at < :postedTo)
        """;

    String COMMENT_FILTER = "(NOT :failed OR " + OPEN_COMMENT_FAILURE + ") AND (CAST(:reason AS text) IS NULL OR "
            + COMMENT_FAILURE_REASON + " = :reason) AND " + POSTED_IN_WINDOW;

    @Query(
            value = WORK_COMMENTS + """
        SELECT copy_id AS "copyId", feedback_id AS "feedbackId", review_id AS "reviewId", item_id AS "itemId",
               comment_state AS state, posted_at AS "postedAt", attempted_at AS "attemptedAt"
        FROM comments
        WHERE\s""" + COMMENT_FILTER + """
        ORDER BY CASE WHEN\s"""
                    + OPEN_COMMENT_FAILURE + "\n" + """
          THEN 0 ELSE 1 END,
          COALESCE(posted_at, attempted_at) DESC, copy_id DESC
        """,
            nativeQuery = true)
    List<WorkComment> workComments(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews,
            @Param("failed") boolean failed,
            @Param("reason") @Nullable String reason,
            @Param("postedFrom") @Nullable Instant postedFrom,
            @Param("postedTo") @Nullable Instant postedTo,
            Pageable pageable);

    @Query(
            value = WORK_COMMENTS + "SELECT count(*) FROM comments WHERE " + COMMENT_FILTER,
            nativeQuery = true)
    long countWorkComments(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews,
            @Param("failed") boolean failed,
            @Param("reason") @Nullable String reason,
            @Param("postedFrom") @Nullable Instant postedFrom,
            @Param("postedTo") @Nullable Instant postedTo);

    @Query(value = WORK_COMMENTS + """
        SELECT CAST(posted_at AT TIME ZONE 'UTC' AS date) AS day, count(*) AS count
        FROM comments
        WHERE posted_at >= :from AND posted_at < :to
        GROUP BY day
        ORDER BY day
        """, nativeQuery = true)
    List<PostedDay> postedCommentsByDay(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Query(value = LOCATED + """
        SELECT state,
               COUNT(*) FILTER (WHERE created_at >= :split) AS "currentCount",
               COUNT(*) FILTER (WHERE created_at < :split) AS "previousCount"
        FROM located
        WHERE destination = 'ON_WORK' AND created_at >= :from AND created_at < :to
        GROUP BY state
        """, nativeQuery = true)
    List<DeliveryOutcome> publicDeliveryOutcomes(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews,
            @Param("from") Instant from,
            @Param("split") Instant split,
            @Param("to") Instant to);

    interface DeliveryOutcome {
        FeedbackState getState();

        long getCurrentCount();

        long getPreviousCount();
    }

    interface PostedDay {
        LocalDate getDay();

        int getCount();
    }

    @Query(value = WORK_COMMENTS + """
        SELECT count(*) AS count,\s""" + COMMENT_FAILURE_REASON + """
         AS reason, min(failed_at) AS "oldestFailure"
        FROM comments
        WHERE\s""" + OPEN_COMMENT_FAILURE + "\n" + """
        GROUP BY reason
        ORDER BY count DESC, reason
        """, nativeQuery = true)
    List<DeliveryFailure> openDeliveryFailures(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    interface DeliveryFailure extends CountRow {
        Instant getOldestFailure();
    }

    interface WorkComment {
        UUID getCopyId();

        UUID getFeedbackId();

        UUID getReviewId();

        @Nullable
        Long getItemId();

        String getState();

        @Nullable
        Instant getPostedAt();

        Instant getAttemptedAt();
    }

    String RECEIPTS = """
        SELECT cp.external_ref AS externalRef,cp.external_url AS url
        FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE cp.state IN (:states) AND cp.external_ref IS NOT NULL
        """;

    String ISSUE_RECEIPTS = RECEIPTS + " AND f.item_id=ANY(CAST(:itemIds AS bigint[])) AND c.kind=:summaryKind";
    String PULL_REQUEST_RECEIPTS = RECEIPTS + " AND f.workspace_id=:workspaceId AND f.item_id=:itemId";

    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    @Query(value = ISSUE_RECEIPTS, nativeQuery = true)
    List<Receipt> issueReceipts(Long[] itemIds, String summaryKind, List<String> states);

    @Query(value = PULL_REQUEST_RECEIPTS, nativeQuery = true)
    List<Receipt> pullRequestReceipts(long workspaceId, long itemId, List<String> states);

    interface Receipt {
        String getExternalRef();

        @Nullable
        String getUrl();
    }

    @Query(value = LOCATED + "SELECT id,location FROM located WHERE id IN (:ids)", nativeQuery = true)
    List<LocationRow> locations(
            @Param("workspaceId") long workspaceId,
            @Param("ids") Collection<UUID> ids,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    interface LocationRow {
        UUID getId();

        FeedbackLocation getLocation();
    }

    @Query(value = """
        SELECT DISTINCT f.id
        FROM feedback f JOIN feedback_copy c ON c.workspace_id=f.workspace_id AND c.feedback_id=f.id
        JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=f.id
        WHERE f.workspace_id=:workspaceId AND f.item_id=:itemId
          AND (cp.state IN ('POSTED','WRITE_STARTED')
               OR (cp.state='RETRACTED' AND cp.readback='TRANSIENT' AND c.removal_asked_at IS NOT NULL))
          AND cp.seen <> 'GONE'
          AND coalesce(cp.external_ref,cp.edited_ref) IN (:refs)
        """, nativeQuery = true)
    List<UUID> commentsOn(long workspaceId, long itemId, List<String> refs);
}
