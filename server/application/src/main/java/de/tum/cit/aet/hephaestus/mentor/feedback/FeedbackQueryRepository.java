package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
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
    /** The developer's open Not met results of the practice, each piece of work once. */
    @Query("""
        SELECT r FROM Result r
        WHERE r.workspaceId = :workspaceId AND r.developerId = :developerId
          AND r.practiceId = :practiceId AND r.endedAt IS NULL
          AND r.outcome = de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome.NOT_MET
          AND r.evidenceVersion =\s""" + EvidenceVersion.CAPTURED + """
          AND r.recordedAt > :since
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
    // One piece can cite the same practice more than once. Look for its first subsequent assessment,
    // including one on different work, only after it reached the person. A trial or a replay cannot count.
    String FOLLOW_UP = """
        SELECT p.*, next_result.id AS later_id, next_result.outcome AS later_outcome
        FROM (
          SELECT DISTINCT f.workspace_id, f.id, f.review_id, f.person_account_id, f.delivered_at,
            f.created_at, f.state, b.practice_id
          FROM candidates f JOIN text_source b ON b.workspace_id=f.workspace_id AND b.feedback_id=f.id
          WHERE b.review_audience = 'OPERATIONAL'
        ) p
        LEFT JOIN LATERAL (
          SELECT r.id, r.outcome FROM result r
          JOIN review v ON v.workspace_id=r.workspace_id AND v.id=r.review_id
          WHERE r.workspace_id=p.workspace_id AND r.practice_id=p.practice_id
            AND r.person_account_id=p.person_account_id AND r.recorded_at > p.delivered_at
            AND r.review_id<>p.review_id AND r.ended_at IS NULL
            AND v.kind='ITEM' AND v.origin NOT IN ('REQUEST','BACKFILL') AND v.audience='OPERATIONAL'
            AND r.outcome IN ('MET','NOT_MET') AND r.evidence_version<>""" + " " + EvidenceVersion.MIGRATED + """
            AND NOT EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id
                AND m.result_id=r.id AND m.kind='INCORRECT' AND m.removed_at IS NULL)
          ORDER BY r.recorded_at,r.id LIMIT 1
        ) next_result ON true
        """;

    /**
     * {@code :filter} is what {@link FeedbackListReadQuery} makes of a {@link FeedbackQueryFilter}. The filter by
     * practice sees only the sources that staff may read: a staff role grants no access to personal results (ADR 0125,
     * amendment of 6 December, item 5).
     */
    String SCOPED = LOCATED + """
        , requested AS (SELECT CAST(:filter AS jsonb) AS q), scoped AS NOT MATERIALIZED (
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
                AND q->'practiceIds' @> to_jsonb(b.practice_id) AND b.review_audience = 'OPERATIONAL'
            ))
        )
        """;

    // Decide visibility after choosing the latest revision. Clearing an answer must not revive an older one.
    @Query(value = SCOPED + """
        SELECT f.id, COALESCE(r.resolution, 'ANSWERED') AS answer
        FROM scoped f JOIN LATERAL (
          SELECT a.admins_may_read, a.resolution, a.usefulness, a.comment IS NOT NULL AS has_note
          FROM feedback_response a WHERE a.workspace_id=f.workspace_id AND a.feedback_id=f.id
          ORDER BY a.created_at DESC, CAST(a.id AS text) DESC LIMIT 1
        ) r ON r.admins_may_read
        WHERE f.state='DELIVERED' AND (r.resolution IS NOT NULL OR r.usefulness IS NOT NULL OR r.has_note)
        """, nativeQuery = true)
    List<CurrentAnswer> currentAnswers(long workspaceId, String filter);

    interface CurrentAnswer {
        UUID getId();

        String getAnswer();
    }

    String FILTERED = SCOPED + """
        , candidates AS NOT MATERIALIZED (
          SELECT f.* FROM scoped f CROSS JOIN requested
          WHERE q->>'answer' IS NULL OR (q->'answers'->>CAST(f.id AS text) IS NOT NULL
            AND (q->>'answer'='ANSWERED' OR q->'answers'->>CAST(f.id AS text)=q->>'answer'))
        ), follow_up AS (
        """ + FOLLOW_UP + """
        ), filtered AS (
          SELECT f.* FROM candidates f CROSS JOIN requested
          WHERE q->>'assessment' IS NULL OR EXISTS (
             SELECT 1 FROM follow_up a WHERE a.id=f.id AND a.state='DELIVERED'
               AND (q->>'practiceIds' IS NULL OR q->'practiceIds' @> to_jsonb(a.practice_id))
               AND coalesce(a.later_outcome, 'NONE') = q->>'assessment'
          )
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

    @Query(value = LOCATED + """
        , candidates AS (SELECT * FROM located WHERE id=:feedbackId), follow_up AS (
        """ + FOLLOW_UP + """
        ) SELECT later_id FROM follow_up WHERE later_id IS NOT NULL
        """, nativeQuery = true)
    List<UUID> laterResults(long workspaceId, UUID feedbackId);

    @Query(value = FILTERED + """
        SELECT practice_id AS "practiceId", CAST(date_trunc('week', created_at AT TIME ZONE 'UTC') AS date) AS week,
            count(*) AS pieces, count(*) FILTER (WHERE state IN ('WITHHELD','REJECTED')) AS withheld,
            count(*) FILTER (WHERE state='DELIVERED') AS delivered,
            count(q->'answers'->>CAST(id AS text)) AS answered,
            count(*) FILTER (WHERE q->'answers'->>CAST(id AS text)='ADDRESSED') AS addressed,
            count(*) FILTER (WHERE q->'answers'->>CAST(id AS text)='DISAGREE') AS disagree,
            count(*) FILTER (WHERE state='DELIVERED' AND later_outcome='MET') AS met,
            count(*) FILTER (WHERE state='DELIVERED' AND later_outcome='NOT_MET') AS "notMet"
        FROM follow_up CROSS JOIN requested
        WHERE (q->>'practiceIds' IS NULL OR q->'practiceIds' @> to_jsonb(practice_id))
          AND (q->>'assessment' IS NULL OR (state='DELIVERED' AND coalesce(later_outcome, 'NONE')=q->>'assessment'))
        GROUP BY practice_id, week ORDER BY week, practice_id
        """, nativeQuery = true)
    List<PracticeWeek> practices(long workspaceId, String filter);

    interface PracticeWeek {
        long getPracticeId();

        LocalDate getWeek();

        int getPieces();

        int getWithheld();

        int getDelivered();

        int getAnswered();

        int getAddressed();

        int getDisagree();

        int getMet();

        int getNotMet();
    }

    @Query(value = FILTERED + """
        SELECT f.* FROM filtered f CROSS JOIN requested
        ORDER BY CASE WHEN q->>'sort'='OLDEST' THEN f.created_at END ASC,
          CASE WHEN q->>'sort'='OLDEST' THEN f.id END ASC,
          f.created_at DESC,f.id DESC
        """, nativeQuery = true)
    List<Feedback> page(@Param("workspaceId") long workspaceId, @Param("filter") String filter, Pageable pageable);

    /** How many rows {@link #page} selects. Each row has one location, so the counts by location add up to them all. */
    default long countMatching(long workspaceId, String filter) {
        return counts(workspaceId, filter, true).stream()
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
            @Param("byLocation") boolean byLocation);

    interface CountRow {
        String getReason();

        int getCount();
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

    @Query(value = WORK_COMMENTS + """
        SELECT copy_id AS "copyId", feedback_id AS "feedbackId", review_id AS "reviewId", item_id AS "itemId",
               comment_state AS state, posted_at AS "postedAt", attempted_at AS "attemptedAt"
        FROM comments
        WHERE\s""" + COMMENT_FILTER + """
        ORDER BY CASE WHEN\s""" + OPEN_COMMENT_FAILURE + "\n" + """
          THEN 0 ELSE 1 END,
          COALESCE(posted_at, attempted_at) DESC, copy_id DESC
        """, nativeQuery = true)
    List<WorkComment> workComments(
            @Param("workspaceId") long workspaceId,
            @Param("failed") boolean failed,
            @Param("reason") @Nullable String reason,
            @Param("postedFrom") @Nullable Instant postedFrom,
            @Param("postedTo") @Nullable Instant postedTo,
            Pageable pageable);

    @Query(value = WORK_COMMENTS + "SELECT count(*) FROM comments WHERE " + COMMENT_FILTER, nativeQuery = true)
    long countWorkComments(
            @Param("workspaceId") long workspaceId,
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
            @Param("workspaceId") long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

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

    @Query(
            value = WORK_COMMENTS + """
        SELECT count(*) AS count,\s""" + COMMENT_FAILURE_REASON + """
         AS reason, min(failed_at) AS "oldestFailure"
        FROM comments
        WHERE\s""" + OPEN_COMMENT_FAILURE + "\n" + """
        GROUP BY reason
        ORDER BY count DESC, reason
        """,
            nativeQuery = true)
    List<DeliveryFailure> openDeliveryFailures(@Param("workspaceId") long workspaceId);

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
    List<LocationRow> locations(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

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
