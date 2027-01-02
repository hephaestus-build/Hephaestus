package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.SharedFeedback;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.support.PageableUtils;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The comments on the work that told a Finding. The caller has bound the workspace. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
class FeedbackQueryRepository {
    private static final String MESSAGES = """
        SELECT DISTINCT ON (v.id) v.id, r.id AS review_id, f.item_id, r.item_kind, p.account_id AS person,
          p.receipt, p.delivered_at, p.took_back AS withdrawn
        """ + SharedFeedback.READABLE;

    private static final String NEWEST = " ORDER BY v.id, p.delivered_at DESC, p.receipt, p.person";

    private static final String FILTERED = "WITH messages AS (" + MESSAGES + NEWEST + """
        ), requested AS (SELECT CAST(:filter AS jsonb) AS q), filtered AS (
          SELECT f.* FROM messages f CROSS JOIN requested
          WHERE (q->>'reviewId' IS NULL OR f.review_id=CAST(q->>'reviewId' AS uuid))
            AND (q->>'itemId' IS NULL OR f.item_id=CAST(q->>'itemId' AS bigint))
            AND (q->>'itemKind' IS NULL OR f.item_kind=q->>'itemKind')
            AND (q->>'destination' IS NULL OR jsonb_exists(q->'destination','ON_WORK'))
            AND (q->>'state' IS NULL OR jsonb_exists(q->'state','DELIVERED'))
            AND q->>'stopReason' IS NULL
            AND (q->>'tool' IS NULL OR split_part(f.item_kind,'.',1)=lower(q->>'tool'))
            AND (q->>'withdrawn' IS NULL OR f.withdrawn=CAST(q->>'withdrawn' AS boolean))
            AND (q->>'partlyDelivered' IS NULL OR q->>'partlyDelivered'='false')
            AND (q->>'from' IS NULL OR f.delivered_at>=CAST(q->>'from' AS timestamptz))
            AND (q->>'to' IS NULL OR f.delivered_at<CAST(q->>'to' AS timestamptz))
            AND (q->>'practiceIds' IS NULL OR EXISTS (
              SELECT b.learning_entry_id FROM reviews.finding_basis b
              WHERE b.workspace_id=:ws AND b.finding_version_id=f.id
                AND q->'practiceIds' @> to_jsonb(b.learning_entry_id)
              UNION ALL
              SELECT l.learning_entry_id FROM reviews.finding_learning l
              WHERE l.workspace_id=:ws AND l.finding_version_id=f.id
                AND q->'practiceIds' @> to_jsonb(l.learning_entry_id)))
        )
        """;

    /** @param id the version of the Finding that the comment told */
    record Message(
            UUID id,
            UUID reviewId,
            long itemId,
            String itemKind,
            @Nullable Long person,
            String receipt,
            Instant deliveredAt,
            boolean withdrawn) {}

    record KindCount(String kind, int count) {}

    private final JdbcClient jdbc;

    public Optional<Message> message(long ws, UUID id) {
        return jdbc.sql(MESSAGES + " AND v.id=:id" + NEWEST)
                .param("ws", ws)
                .param("id", id)
                .query(FeedbackQueryRepository::message)
                .optional();
    }

    public List<Message> ofReview(long ws, UUID review) {
        return jdbc.sql(MESSAGES + " AND r.id=:review" + NEWEST)
                .param("ws", ws)
                .param("review", review)
                .query(FeedbackQueryRepository::message)
                .list();
    }

    public List<Message> page(long ws, String filter, Pageable pageable) {
        return jdbc.sql(FILTERED + """
                SELECT f.* FROM filtered f CROSS JOIN requested
                ORDER BY CASE WHEN q->>'sort'='OLDEST' THEN f.delivered_at END ASC,
                  CASE WHEN q->>'sort'='OLDEST' THEN f.id END ASC,
                  f.delivered_at DESC,f.id DESC
                LIMIT :size OFFSET :offset
                """)
                .param("ws", ws)
                .param("filter", filter)
                .param("size", pageable.getPageSize())
                .param("offset", PageableUtils.getOffsetAsInteger(pageable))
                .query(FeedbackQueryRepository::message)
                .list();
    }

    public long countMatching(long ws, String filter) {
        return countsByKind(ws, filter).stream().mapToLong(KindCount::count).sum();
    }

    public List<KindCount> countsByKind(long ws, String filter) {
        return jdbc.sql(FILTERED + "SELECT f.item_kind,count(*) FROM filtered f GROUP BY f.item_kind")
                .param("ws", ws)
                .param("filter", filter)
                .query((row, _) -> new KindCount(row.getString(1), row.getInt(2)))
                .list();
    }

    private static Message message(ResultSet row, int number) throws SQLException {
        return new Message(
                row.getObject("id", UUID.class),
                row.getObject("review_id", UUID.class),
                row.getLong("item_id"),
                row.getString("item_kind"),
                row.getObject("person", Long.class),
                row.getString("receipt"),
                row.getTimestamp("delivered_at").toInstant(),
                row.getBoolean("withdrawn"));
    }
}
