package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewQueriesImpl implements ReviewQueries {
    private final ReviewPracticeFilters practices;
    private final AgentRuns runs;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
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

    @Override
    public long countMatching(long ws, ReviewFilterParams filter) {
        return count(selection(ws, filter, false));
    }

    private long count(Selection selection) {
        return selection
                .query(session(), "SELECT count(*) FROM review q" + selection.where(), Long.class)
                .getSingleResult();
    }

    @Override
    public List<ReviewSignals.Attempt> attempts(
            long ws, ReviewFilterParams filter, ReviewSignals.Signal signal, @Nullable Long version) {
        var selection = selection(ws, filter, true);
        var where = new StringBuilder(selection.where());
        var params = selection.params();
        add(where, params, "p.practice_version_id=:version", "version", version);
        switch (signal) {
            case ATTEMPT -> {}
            case NO_RESULT -> {
                // Older assignments can have several results and no single link. They did produce results.
                add(
                        where,
                        params,
                        "m.reason IS DISTINCT FROM :ambiguous",
                        "ambiguous",
                        ReviewItem.LEGACY_AMBIGUOUS_RESULTS);
                where.append(" AND m.result_id IS NULL AND (m.state='WITHHELD' OR p.status IN ('FAILED','WITHHELD')"
                        + " OR q.status IN ('COMPLETE','PARTIAL','FAILED','CANCELLED'))");
            }
            case INCORRECT ->
                where.append(" AND EXISTS (SELECT 1 FROM result_mark mark WHERE mark.workspace_id=r.workspace_id"
                        + " AND mark.result_id=r.id AND mark.kind='INCORRECT' AND mark.removed_at IS NULL)");
            case MET, NOT_MET, DOES_NOT_APPLY, COULD_NOT_DETERMINE ->
                add(where, params, "r.outcome=:outcome", "outcome", signal.name());
            default -> where.append(" AND r.id IS NOT NULL");
        }
        // Only a producing review owns a finding. Reuse does not create another disputed result.
        String sql = """
                SELECT q.id AS review_id,q.created_at,q.status,coalesce(m.item_id,q.item_id) AS item_id,p.practice_id,p.practice_version_id,
                       p.status AS practice_status,m.state,r.id AS result_id,r.outcome
                FROM review q
                JOIN review_practice p ON p.workspace_id=q.workspace_id AND p.review_id=q.id
                LEFT JOIN review_item m ON m.workspace_id=p.workspace_id AND m.review_id=p.review_id AND m.practice_id=p.practice_id
                LEFT JOIN result r ON r.workspace_id=m.workspace_id AND r.id=m.result_id AND r.review_id=q.id
                  AND r.practice_id=p.practice_id AND r.item_id=m.item_id AND\s""" + BoardAudience.STAFF_RESULT
                + where + " AND q.audience='OPERATIONAL' AND q." + ReviewRepository.REVIEWED_WORK
                + " ORDER BY q.created_at"
                + (filter.sort() == ReviewListSort.OLDEST ? " ASC,q.id ASC" : " DESC,q.id DESC")
                + ",p.practice_id,m.item_id LIMIT " + (ReviewSignals.MAX_ROWS + 1);
        return selection.query(session(), sql, ReviewSignals.Attempt.class).getResultList();
    }

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private Selection selection(long ws, ReviewFilterParams filter, boolean attempts) {
        var where = new StringBuilder(" WHERE q.workspace_id=:ws AND " + ReviewRepository.IN_REVIEW_HISTORY);
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        add(where, params, "q.id=:id", "id", filter.reviewId());
        add(
                where,
                params,
                attempts ? "coalesce(m.item_id,q.item_id)=:item" : "q.item_id=:item",
                "item",
                filter.itemId());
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
        UUID[] heldRuns = null;
        if (filter.queueState() != null) {
            where.append(" AND EXISTS(SELECT 1 FROM review_job j WHERE j.workspace_id=q.workspace_id AND"
                    + " j.review_id=q.id AND " + queueStatePredicate(filter.queueState()) + ")");
            // The waits belong to Agent Runs, so it says which runs the budget holds.
            if (filter.queueState() != ReviewQueueState.RUNNING) heldRuns = runs.queuedHeld(ws, AgentRunHold.BUDGET);
        }
        if (attempts) {
            practices.bySlug(ws, filter.practiceSlug(), filter.groupSlug(), "p.practice_id", where, params);
        } else if (filter.practiceSlug() != null || filter.groupSlug() != null) {
            var basis = new StringBuilder(
                    "EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id"
                            // An incorrect mark does not change the match: on a personal review the filter would
                            // tell staff the practice whose observation is marked, which the observation's own
                            // route does not show.
                            // A practice filter must not reveal what a board review found.
                            + " AND " + BoardAudience.RESULT);
            practices.bySlug(ws, filter.practiceSlug(), filter.groupSlug(), "r.practice_id", basis, params);
            where.append(" AND " + basis + ")");
        }
        return new Selection(where.toString(), params, heldRuns);
    }

    @SuppressWarnings("ArrayRecordComponent") // Never compared.
    private record Selection(String where, Map<String, Object> params, UUID @Nullable [] heldRuns) {
        /** The held runs go apart: {@code setProperties} would spread an array over one parameter for each element. */
        <T> NativeQuery<T> query(Session session, String sql, Class<T> type) {
            var query = session.createNativeQuery(sql, type).setProperties(params);
            return heldRuns == null ? query : query.setParameter("heldRuns", heldRuns, UUID[].class);
        }
    }

    /**
     * The queue's own split of a job, as {@code ReviewRuntimeRepository#queueCountsAt} counts it, so a
     * figure of the queue and the list it opens agree. The held runs are a subquery, which PostgreSQL
     * reads once and hashes: it would parse and search an array again for each job. Without
     * {@code IS TRUE} it would join the subquery, expect ten runs and look up each job on its own.
     */
    static String queueStatePredicate(ReviewQueueState state) {
        return switch (state) {
            case WAITING -> "j.status='QUEUED' AND j.run_id NOT IN (SELECT unnest(CAST(:heldRuns AS uuid[])))";
            case HELD -> "j.status='QUEUED' AND (j.run_id IN (SELECT unnest(CAST(:heldRuns AS uuid[])))) IS TRUE";
            case RUNNING -> "j.status='RUNNING'";
        };
    }

    private static void add(
            StringBuilder where, Map<String, Object> params, String sql, String key, @Nullable Object value) {
        if (value != null) {
            where.append(" AND " + sql);
            params.put(key, value);
        }
    }
}
