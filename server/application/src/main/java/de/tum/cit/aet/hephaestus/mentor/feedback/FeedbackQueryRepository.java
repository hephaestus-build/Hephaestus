package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackLocation;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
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
              WHEN 'ON_WORK' THEN CASE WHEN provider.type IN ('GITHUB','GITLAB') THEN provider.type ELSE 'OTHER_WORK' END
            END AS location,
            (SELECT d.action='WITHDRAW' FROM (""" + FeedbackVisibilitySql.LATEST + """
            ) d) AS withdrawn,
            CASE WHEN f.stop_reason IN (""" + StaffStopReasons.NOT_SENT_AGAIN_SQL + """
            ) THEN 'NOT_SENT_AGAIN' ELSE f.stop_reason END AS shown_stop_reason,
            i.kind AS item_kind
          FROM feedback f
          LEFT JOIN item i ON i.id=f.item_id AND i.workspace_id=f.workspace_id
          LEFT JOIN item holder ON holder.id=i.parent_id AND holder.workspace_id=i.workspace_id
          LEFT JOIN pull_request_review pr ON i.kind='scm.pull_request_review' AND pr.id=i.source_id
          LEFT JOIN issue work ON work.id=CASE WHEN i.kind='scm.pull_request_review' THEN pr.pull_request_id
            WHEN i.kind IN ('scm.issue','scm.pull_request') THEN i.source_id END
          LEFT JOIN repository repo ON repo.id=CASE i.kind WHEN 'scm.repository' THEN i.source_id
            WHEN 'scm.file' THEN holder.source_id ELSE work.repository_id END
          LEFT JOIN identity_provider provider ON provider.id=repo.provider_id
          WHERE f.workspace_id=:workspaceId AND\s"""
            + TeamAudience.FEEDBACK_READABLE + """
        )
        """;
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
            AND ((q->>'practiceSlug' IS NULL AND q->>'groupSlug' IS NULL) OR EXISTS (
              SELECT 1 FROM feedback_basis b JOIN result r ON r.id=b.result_id AND r.workspace_id=b.workspace_id
              JOIN practice p ON p.id=r.practice_id AND p.workspace_id=r.workspace_id
              LEFT JOIN practice_group g ON g.id=p.group_id AND g.workspace_id=p.workspace_id
              WHERE b.feedback_id=f.id AND b.workspace_id=f.workspace_id
                AND (q->>'practiceSlug' IS NULL OR p.slug=q->>'practiceSlug')
                AND (q->>'groupSlug' IS NULL OR g.slug=q->>'groupSlug')
                AND\s""" + TeamAudience.STAFF_RESULT + """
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
          AND c.kind='CHAT_TURN' AND c.posted_at IS NOT NULL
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

    String ISSUE_RECEIPTS = """
        SELECT i.source_id AS issueId,c.external_ref AS externalRef,c.external_url AS url
        FROM feedback_copy c JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
        JOIN item i ON i.id=f.item_id AND i.workspace_id=f.workspace_id
        JOIN item parent ON parent.id=i.parent_id AND parent.workspace_id=i.workspace_id
        WHERE i.kind=:issueKind AND c.kind=:summaryKind AND c.state IN (:states)
          AND c.external_ref IS NOT NULL
        """;

    @WorkspaceAgnostic("Provider-ingest provenance for the same native issue across its monitoring workspaces")
    @Query(value = ISSUE_RECEIPTS + " AND i.source_id=:issueId", nativeQuery = true)
    List<IssueReceipt> issueReceipts(
            @Param("issueId") long issueId,
            @Param("issueKind") String issueKind,
            @Param("summaryKind") String summaryKind,
            @Param("states") List<String> states);

    @WorkspaceAgnostic("Provider-ingest provenance for a repository's issues across its monitoring workspaces;"
            + " the caller's workspace must monitor the repository")
    @Query(value = ISSUE_RECEIPTS + """
        AND parent.source_id=:repositoryId
        AND EXISTS (
          SELECT 1 FROM item permitted
          WHERE permitted.workspace_id=:workspaceId AND permitted.kind=parent.kind
            AND permitted.source_id=parent.source_id
        )
        """, nativeQuery = true)
    List<IssueReceipt> repositoryReceipts(
            @Param("workspaceId") long workspaceId,
            @Param("repositoryId") long repositoryId,
            @Param("issueKind") String issueKind,
            @Param("summaryKind") String summaryKind,
            @Param("states") List<String> states);

    interface IssueReceipt {
        long getIssueId();

        String getExternalRef();

        @Nullable
        String getUrl();
    }

    @Query(value = """
        WITH receipts AS (
          SELECT c.external_ref,c.external_url FROM feedback_copy c
          JOIN feedback f ON f.id=c.feedback_id AND f.workspace_id=c.workspace_id
          JOIN item i ON i.id=f.item_id AND i.workspace_id=f.workspace_id
          WHERE i.workspace_id=:workspaceId AND i.kind=:pullRequestKind AND i.source_id=:pullRequestId
            AND c.state IN (:states) AND c.external_ref IS NOT NULL
        ), mirrored AS (
          SELECT 'general' AS kind,c.native_id,'issuecomment-' AS anchor,ip.type AS provider
          FROM issue_comment c JOIN identity_provider ip ON ip.id=c.provider_id
          JOIN issue work ON work.id=c.issue_id AND work.provider_id=c.provider_id
          WHERE work.id=:pullRequestId AND work.issue_type='PULL_REQUEST'
          UNION ALL
          SELECT 'inline',c.native_id,'discussion_r',ip.type FROM pull_request_review_comment c
          JOIN identity_provider ip ON ip.id=c.provider_id
          JOIN issue work ON work.id=c.pull_request_id AND work.provider_id=c.provider_id
          WHERE work.id=:pullRequestId AND work.issue_type='PULL_REQUEST'
          UNION ALL
          SELECT 'review',r.native_id,'pullrequestreview-',ip.type FROM pull_request_review r
          JOIN identity_provider ip ON ip.id=r.provider_id
          JOIN issue work ON work.id=r.pull_request_id AND work.provider_id=r.provider_id
          WHERE work.id=:pullRequestId AND work.issue_type='PULL_REQUEST' AND ip.type='GITHUB'
        )
        SELECT m.kind,m.native_id AS nativeId FROM mirrored m WHERE EXISTS (
          SELECT 1 FROM receipts r WHERE (m.provider='GITLAB' AND r.external_ref IN (
            'gid://gitlab/Note/'||m.native_id,'gid://gitlab/DiffNote/'||m.native_id,CAST(m.native_id AS text)))
          OR (m.provider='GITHUB' AND split_part(r.external_url,'#',2)=m.anchor||m.native_id))
        """, nativeQuery = true)
    List<CommentReceipt> pullRequestReceipts(
            @Param("workspaceId") long workspaceId,
            @Param("pullRequestId") long pullRequestId,
            @Param("pullRequestKind") String pullRequestKind,
            @Param("states") List<String> states);

    interface CommentReceipt {
        String getKind();

        long getNativeId();
    }

    @Query(value = LOCATED + "SELECT id,location FROM located WHERE id IN (:ids)", nativeQuery = true)
    List<LocationRow> locations(
            @Param("workspaceId") long workspaceId,
            @Param("ids") Collection<UUID> ids,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    @Query("SELECT r.origin FROM Review r WHERE r.workspaceId=:workspaceId AND r.id IN :reviewIds")
    List<ReviewOrigin> reviewOrigins(
            @Param("workspaceId") long workspaceId, @Param("reviewIds") Collection<UUID> reviewIds);

    interface LocationRow {
        UUID getId();

        FeedbackLocation getLocation();
    }
}
