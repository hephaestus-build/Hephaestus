package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.SharedFeedback;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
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
    private static final String MESSAGES =
            """
        SELECT DISTINCT ON (v.id) v.id, r.id AS review_id, v.item_id, r.item_kind, p.account_id AS person,
          p.receipt, p.delivered_at, p.took_back AS withdrawn
        """ + SentFeedbackAdapter.ON_WORK + SharedFeedback.SHARED + " WHERE v.workspace_id=:ws AND NOT v.leaving";

    private static final String NEWEST = " ORDER BY v.id, p.delivered_at DESC, p.receipt, p.person";

    private static final String FILTERED = "WITH messages AS (" + MESSAGES + NEWEST + """
        ), requested AS (SELECT CAST(:filter AS jsonb) AS q), filtered AS (
          SELECT f.* FROM messages f CROSS JOIN requested
          WHERE (q->>'reviewId' IS NULL OR f.review_id=CAST(q->>'reviewId' AS uuid))
            AND (q->>'itemId' IS NULL OR f.item_id=CAST(q->>'itemId' AS bigint))
            AND (q->>'itemKind' IS NULL OR f.item_kind=q->>'itemKind')
            AND (q->>'tool' IS NULL OR split_part(f.item_kind,'.',1)=lower(q->>'tool'))
            AND (q->>'withdrawn' IS NULL OR f.withdrawn=CAST(q->>'withdrawn' AS boolean))
            AND (q->>'from' IS NULL OR f.delivered_at>=CAST(q->>'from' AS timestamptz))
            AND (q->>'to' IS NULL OR f.delivered_at<CAST(q->>'to' AS timestamptz))
            AND (q->>'practiceIds' IS NULL OR EXISTS (
              SELECT 1 FROM public.finding_entry_view l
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

    record OnItem(long item, String kind, int count) {}

    private final JdbcClient jdbc;

    public Optional<Message> message(long ws, UUID id) {
        return jdbc.sql(MESSAGES + " AND v.id=:id" + NEWEST)
                .param("ws", ws)
                .param("id", id)
                .query(FeedbackQueryRepository::message)
                .optional();
    }

    public List<Message> ofReview(long ws, UUID review) {
        return jdbc.sql(MESSAGES + """
                 AND r.id=:review AND v.finding_id IN (
                  SELECT b.finding_id FROM public.finding_version_view b WHERE b.workspace_id=:ws AND b.review_id=:review)
                """ + NEWEST)
                .param("ws", ws)
                .param("review", review)
                .query(FeedbackQueryRepository::message)
                .list();
    }

    /** @param items the work that the reader may open */
    public List<Message> page(long ws, String filter, Collection<Long> items, Pageable pageable) {
        return jdbc.sql(FILTERED + """
                SELECT f.* FROM filtered f CROSS JOIN requested WHERE f.item_id=ANY(:items)
                ORDER BY CASE WHEN q->>'sort'='OLDEST' THEN f.delivered_at END ASC,
                  CASE WHEN q->>'sort'='OLDEST' THEN f.id END ASC,
                  f.delivered_at DESC,f.id DESC
                LIMIT :size OFFSET :offset
                """)
                .param("ws", ws)
                .param("filter", filter)
                .param("items", items.toArray(Long[]::new))
                .param("size", pageable.getPageSize())
                .param("offset", PageableUtils.getOffsetAsInteger(pageable))
                .query(FeedbackQueryRepository::message)
                .list();
    }

    public List<OnItem> byItem(long ws, String filter) {
        return jdbc.sql(FILTERED
                        + "SELECT f.item_id,f.item_kind,count(*) FROM filtered f GROUP BY f.item_id,f.item_kind")
                .param("ws", ws)
                .param("filter", filter)
                .query((row, _) -> new OnItem(row.getLong(1), row.getString(2), row.getInt(3)))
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
