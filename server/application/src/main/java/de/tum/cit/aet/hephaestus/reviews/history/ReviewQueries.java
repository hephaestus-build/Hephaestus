package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewQueries {
    private final OwnerScope owners;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public Page<Review> search(long ws, ReviewFilterParams filter, Pageable page) {
        var selection = selection(ws, filter, false);
        long total = count(selection);
        var rows = selection
                .query(
                        session(),
                        "SELECT q.* FROM review q" + selection.where()
                                + " ORDER BY "
                                // A hidden review sorts by its UTC day, then by its random id (ADR 0125 decision
                                // 14).
                                + BoardAudience.REVIEW_LISTED_AT
                                + (filter.sort() == ReviewListSort.OLDEST
                                        ? " ASC,q.id::text ASC"
                                        : " DESC,q.id::text DESC")
                                + " LIMIT :limit OFFSET :offset",
                        Review.class)
                .setParameter("limit", page.getPageSize())
                .setParameter("offset", page.getOffset())
                .getResultList();
        return new PageImpl<>(rows, page, total);
    }

    public long countMatching(long ws, ReviewFilterParams filter) {
        return count(selection(ws, filter, false));
    }

    private long count(Selection selection) {
        return selection
                .query(session(), "SELECT count(*) FROM review q" + selection.where(), Long.class)
                .getSingleResult();
    }

    public List<ReviewSignals.Attempt> attempts(
            long ws, ReviewFilterParams filter, ReviewSignals.Signal signal, @Nullable Long version, Pageable page) {
        var selection = selection(ws, filter, true);
        var where = new StringBuilder(selection.where());
        var params = selection.params();
        add(where, params, "a.criterion_version_id=:version", "version", version);
        switch (signal) {
            case ATTEMPT -> {}
            case NO_CHECK -> where.append("""
                 AND c.id IS NULL AND EXISTS (SELECT FROM reviews.review_not_checked n
                    WHERE n.workspace_id=a.workspace_id AND n.review_id=a.review_id AND n.item_id=a.item_id
                      AND n.criterion_id=a.criterion_id AND n.reason<>'CORRECTION_STANDS')
                """);
            case DISPUTED -> where.append("""
                 AND EXISTS (SELECT FROM reviews.dispute d WHERE d.workspace_id=c.workspace_id AND d.decision IS NULL
                    AND (d.check_id=c.id OR d.finding_version_id IN (SELECT k.finding_version_id
                      FROM reviews.check_finding k WHERE k.workspace_id=c.workspace_id AND k.check_id=c.id)))
                """);
            case MET, PARTLY_MET, NOT_MET ->
                add(where, params, "c.status='ANSWERED' AND o.interpretation=:outcome", "outcome", signal.name());
            case DOES_NOT_APPLY -> where.append(" AND c.status='NOT_APPLICABLE'");
            case COULD_NOT_DETERMINE -> where.append(" AND c.status='INCONCLUSIVE'");
            default -> where.append(" AND c.id IS NOT NULL");
        }
        String sql = """
                SELECT q.id AS review_id,q.created_at,q.status,a.item_id,a.criterion_id,a.criterion_version_id,
                       c.id AS check_id,CASE WHEN c.status='ANSWERED' THEN coalesce(o.interpretation,c.status) ELSE c.status END AS outcome
                FROM review q
                JOIN reviews.review_coverage a ON a.workspace_id=q.workspace_id AND a.review_id=q.id
                LEFT JOIN reviews.review_check c ON c.workspace_id=a.workspace_id AND c.review_id=a.review_id
                  AND c.criterion_id=a.criterion_id AND c.item_id=a.item_id
                LEFT JOIN reviews.answer_option o ON o.workspace_id=c.workspace_id
                  AND o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
                """ + where + " AND q.audience='OPERATIONAL' AND q.kind='ITEM' AND q.origin<>'TRIAL'"
                + " AND (c.id IS NULL OR (" + ItemQuestions.VISIBLE_ANSWER + "))"
                + " ORDER BY q.created_at"
                + (filter.sort() == ReviewListSort.OLDEST ? " ASC,q.id ASC" : " DESC,q.id DESC")
                + ",a.criterion_id,a.item_id,c.id";
        return selection
                .query(session(), sql, ReviewSignals.Attempt.class)
                .setFirstResult(Math.toIntExact(page.getOffset()))
                .setMaxResults(page.getPageSize())
                .getResultList();
    }

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private Selection selection(long ws, ReviewFilterParams filter, boolean attempts) {
        var where = new StringBuilder(" WHERE q.workspace_id=:ws AND " + ReviewRepository.IN_REVIEW_HISTORY);
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        add(where, params, "q.id=:id", "id", filter.reviewId());
        add(where, params, attempts ? "a.item_id=:item" : "q.item_id=:item", "item", filter.itemId());
        add(
                where,
                params,
                "q.kind=:kind",
                "kind",
                filter.kind() == null ? null : filter.kind().name());
        // A window matches a hidden review by its UTC day only, as the list sorts it. The plain bounds on created_at
        // follow from the day bounds, so they drop no hidden review.
        var from = filter.from();
        var to = filter.to();
        add(where, params, "q.created_at>=:from AND " + BoardAudience.REVIEW_LISTED_AT + ">=:from", "from", from);
        if (to != null) {
            add(
                    where,
                    params,
                    "q.created_at<:toDayEnd",
                    "toDayEnd",
                    ReviewContentStates.day(to).plus(1, ChronoUnit.DAYS));
            add(where, params, BoardAudience.REVIEW_LISTED_AT + "<:to", "to", to);
        }
        if (filter.status() != null && !filter.status().isEmpty()) {
            add(
                    where,
                    params,
                    "q.status IN (:statuses)",
                    "statuses",
                    filter.status().stream().map(Enum::name).toList());
        }
        if (filter.queueState() != null) {
            owners.ofWorkspaceJob(ws);
            where.append("""
                     AND EXISTS(SELECT 1 FROM review_assignment a LEFT JOIN run_event e ON e.workspace_id=a.workspace_id
                        AND e.run_id=a.run_id AND e.position=a.last_position
                        WHERE a.workspace_id=q.workspace_id AND a.review_id=q.id AND a.ended_at IS NULL
                        AND (a.start_ack_at IS NULL OR coalesce(e.event->'progress'->>'state'='waiting',false))=:waiting)
                    """);
            params.put("waiting", filter.queueState() == ReviewQueueState.WAITING);
        }
        if (filter.practiceSlug() != null) {
            params.put("practice", filter.practiceSlug());
            if (!attempts) {
                where.append("""
                     AND q.audience='OPERATIONAL' AND q.kind='ITEM' AND q.origin<>'TRIAL'
                     AND EXISTS (SELECT FROM reviews.review_check c WHERE c.workspace_id=q.workspace_id
                       AND c.review_id=q.id AND
                    """).append(ItemQuestions.VISIBLE_ANSWER);
            }
            String alias = attempts ? "a" : "c";
            where.append("""
                     AND EXISTS (SELECT FROM public.learning_entry_view e
                       WHERE e.workspace_id=q.workspace_id AND e.type='PRACTICE' AND e.key=:practice
                       AND (EXISTS (SELECT FROM reviews.criterion_basis b WHERE b.workspace_id=e.workspace_id
                         AND b.learning_entry_id=e.id AND b.criterion_version_id=%1$s.criterion_version_id)
                         OR EXISTS (SELECT FROM reviews.criterion_learning l WHERE l.workspace_id=e.workspace_id
                         AND l.learning_entry_id=e.id AND l.criterion_version_id=%1$s.criterion_version_id)))
                    """.formatted(alias));
            if (!attempts) where.append(")");
        }
        return new Selection(where.toString(), params);
    }

    private record Selection(String where, Map<String, Object> params) {
        <T> NativeQuery<T> query(Session session, String sql, Class<T> type) {
            return session.createNativeQuery(sql, type).setProperties(params);
        }
    }

    private static void add(
            StringBuilder where, Map<String, Object> params, String sql, String key, @Nullable Object value) {
        if (value != null) {
            where.append(" AND " + sql);
            params.put(key, value);
        }
    }
}
