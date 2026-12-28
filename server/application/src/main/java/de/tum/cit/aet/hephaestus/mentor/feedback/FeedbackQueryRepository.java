package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import java.time.Instant;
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
        ORDER BY CASE WHEN q->>'sort'='FAILURES_FIRST' AND f.state IN ('FAILED','UNCONFIRMED') THEN 0 ELSE 1 END,
          CASE WHEN q->>'sort'='OLDEST' THEN f.created_at END ASC,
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

    /** Both destinations share a count. The caller never receives a private feedback ID or a target. */
    @Query(value = """
        SELECT COUNT(*) FILTER (WHERE f.delivered_at IS NOT NULL AND f.delivered_at >= :from AND f.delivered_at < :to)
                   AS sent,
               COUNT(*) FILTER (WHERE f.delivered_at IS NULL AND f.state IN ('WITHHELD','FAILED')
                   AND f.created_at >= :from AND f.created_at < :to) AS withheld
        FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.destination IN ('PRACTICE_PAGE','CONVERSATION')
          AND (f.created_at >= :from OR f.delivered_at >= :from)
        """, nativeQuery = true)
    PrivateCounts privateDeliveryCounts(
            @Param("workspaceId") long workspaceId, @Param("from") Instant from, @Param("to") Instant to);

    interface PrivateCounts {
        long getSent();

        long getWithheld();
    }

    @Query(value = LOCATED + """
        SELECT count(*) AS count,
               COALESCE(shown_stop_reason, 'DELIVERY_FAILED') AS reason
        FROM located
        WHERE destination = 'ON_WORK' AND state IN ('FAILED','UNCONFIRMED')
        GROUP BY reason
        ORDER BY count DESC, reason
        """, nativeQuery = true)
    List<CountRow> openDeliveryFailures(
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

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
