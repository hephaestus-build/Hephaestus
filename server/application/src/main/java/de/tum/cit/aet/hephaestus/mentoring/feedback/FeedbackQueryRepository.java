package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.time.Instant;
import de.tum.cit.aet.hephaestus.reviews.check.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
    String MESSAGES = """
        SELECT DISTINCT ON (f.id) f.id, f.check_id, f.problem_id, r.review_id, r.item_id, r.item_kind,
          r.practice_id, r.about_account_id AS person,
          CASE split_part(r.item_kind, '.', 1)
            WHEN 'github' THEN 'GITHUB' WHEN 'gitlab' THEN 'GITLAB' ELSE 'OTHER_WORK'
          END AS location, p.receipt, p.delivered_at, p.took_back AS withdrawn
        """ + CheckCommunicationRepository.SHARED;

    String NEWEST = " ORDER BY f.id, p.delivered_at DESC, p.receipt";

    String FILTERED = "WITH located AS (" + MESSAGES + NEWEST + """
        ), requested AS (SELECT CAST(:filter AS jsonb) AS q), filtered AS (
          SELECT f.* FROM located f CROSS JOIN requested
          WHERE (q->>'reviewId' IS NULL OR f.review_id=CAST(q->>'reviewId' AS uuid))
            AND (q->>'itemId' IS NULL OR f.item_id=CAST(q->>'itemId' AS bigint))
            AND (q->>'itemKind' IS NULL OR f.item_kind=q->>'itemKind')
            AND (q->>'destination' IS NULL OR jsonb_exists(q->'destination','ON_WORK'))
            AND (q->>'state' IS NULL OR jsonb_exists(q->'state','DELIVERED'))
            AND q->>'stopReason' IS NULL
            AND (q->>'location' IS NULL OR f.location=q->>'location')
            AND (q->>'withdrawn' IS NULL OR f.withdrawn=CAST(q->>'withdrawn' AS boolean))
            AND (q->>'partlyDelivered' IS NULL OR q->>'partlyDelivered'='false')
            AND (q->>'from' IS NULL OR f.delivered_at>=CAST(q->>'from' AS timestamptz))
            AND (q->>'to' IS NULL OR f.delivered_at<CAST(q->>'to' AS timestamptz))
            AND (q->>'practiceIds' IS NULL OR q->'practiceIds' @> to_jsonb(f.practice_id))
        )
        """;

    record Message(UUID id, UUID checkId, UUID problemId, UUID reviewId, long itemId, String itemKind,
            long practiceId, @Nullable Long person, String location, String receipt, Instant deliveredAt,
            boolean withdrawn) {}

    @Query(value = MESSAGES + " AND f.id=:id" + NEWEST, nativeQuery = true)
    Optional<Message> message(long ws, UUID id);

    @Query(value = MESSAGES + " AND f.check_id IN (:ids)" + NEWEST, nativeQuery = true)
    List<Message> ofChecks(long ws, Collection<UUID> ids);

    @Query(
            value = "SELECT feedback_content_digest(id) FROM feedback WHERE"
                    + " workspace_id=:workspaceId AND id=:feedbackId",
            nativeQuery = true)
    Optional<String> contentDigest(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    @Query(value = FILTERED + """
        SELECT f.* FROM filtered f CROSS JOIN requested
        ORDER BY CASE WHEN q->>'sort'='OLDEST' THEN f.delivered_at END ASC,
          CASE WHEN q->>'sort'='OLDEST' THEN f.id END ASC,
          f.delivered_at DESC,f.id DESC
        """, nativeQuery = true)
    List<Message> page(long ws, String filter, Pageable pageable);

    default long countMatching(long ws, String filter) {
        return counts(ws, filter).stream().mapToLong(CountRow::getCount).sum();
    }

    @Query(value = FILTERED + """
        SELECT count(*) AS count,location AS reason
        FROM filtered GROUP BY location ORDER BY location
        """, nativeQuery = true)
    List<CountRow> counts(long ws, String filter);

    interface CountRow {
        String getReason();

        int getCount();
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
