package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunHold;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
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
    private static final String RESULT_OF_REVIEW = "r.workspace_id=q.workspace_id AND r.review_id=q.id";
    private static final String RECORDED_PROBLEM =
            "EXISTS(SELECT 1 FROM problem p" + " WHERE p.workspace_id=r.workspace_id AND p.result_id=r.id)";
    private final ReviewPracticeFilters practices;
    private final AgentRuns runs;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Review> search(long ws, ReviewFilterParams filter, @Nullable Long trialRequesterId, Pageable page) {
        var selection = selection(ws, filter, trialRequesterId);
        long total = count(selection);
        var rows = selection
                .query(
                        session(),
                        "SELECT q.* FROM review q" + selection.where()
                                + " ORDER BY "
                                // A hidden review sorts by its UTC day, then by its random id (ADR 0125 decision
                                // 14).
                                + (Boolean.TRUE.equals(filter.mostActionable())
                                        ? "(SELECT count(*) FROM result r WHERE " + RESULT_OF_REVIEW
                                                + " AND r.outcome='NOT_MET' AND " + RECORDED_PROBLEM + ") DESC,"
                                        : "")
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
    public long countMatching(long ws, ReviewFilterParams filter, @Nullable Long trialRequesterId) {
        return count(selection(ws, filter, trialRequesterId));
    }

    private long count(Selection selection) {
        return selection
                .query(session(), "SELECT count(*) FROM review q" + selection.where(), Long.class)
                .getSingleResult();
    }

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private Selection selection(long ws, ReviewFilterParams filter, @Nullable Long trialRequesterId) {
        var where = new StringBuilder(" WHERE q.workspace_id=:ws AND ");
        where.append(
                trialRequesterId == null ? "q." + ReviewRepository.REVIEWED_WORK : ReviewRepository.IN_REVIEW_HISTORY);
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        if (trialRequesterId != null) params.put("reader", trialRequesterId);
        add(where, params, "q.id=:id", "id", filter.reviewId());
        add(where, params, "q.item_id=:item", "item", filter.itemId());
        add(where, params, "q.origin=:origin", "origin", name(filter.origin()));
        add(where, params, "q.batch_id=:batchId", "batchId", filter.batchId());
        if (Boolean.TRUE.equals(filter.excludeTrials())) where.append(" AND q.origin<>'TRIAL'");
        add(where, params, "q.item_kind=:itemKind", "itemKind", filter.itemKind());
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
        if (filter.practiceSlug() != null || filter.groupSlug() != null) {
            var basis = new StringBuilder(
                    "EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id"
                            // A practice filter must not reveal what a board review found.
                            + " AND " + BoardAudience.RESULT);
            practices.bySlug(ws, filter.practiceSlug(), filter.groupSlug(), "r.practice_id", basis, params);
            where.append(" AND " + basis + ")");
        }
        if (filter.failedPractice() != null) {
            var failure = new StringBuilder("EXISTS(SELECT 1 FROM review_practice rp"
                    + " WHERE rp.workspace_id=q.workspace_id AND rp.review_id=q.id AND rp.status='FAILED'");
            var failed = new LinkedHashMap<String, Object>();
            practices.bySlug(ws, filter.failedPractice(), null, "rp.practice_id", failure, failed);
            where.append(" AND NOT ").append(BoardAudience.REVIEW_HIDDEN);
            where.append(" AND ")
                    .append(failure.toString().replace(":practiceIds", ":failedPracticeIds"))
                    .append(")");
            params.put("failedPracticeIds", failed.get("practiceIds"));
        }
        if (filter.searchesResults()) {
            addResultFilters(where, params, filter);
        }
        return new Selection(where.toString(), params, heldRuns);
    }

    private static void addResultFilters(
            StringBuilder where, Map<String, Object> params, ReviewFilterParams filter) {
        where.append(" AND ").append(BoardAudience.REVIEW_Q);
        if (filter.outcome() == null
                && filter.severity() == null
                && filter.mark() == null
                && filter.hasProblem() == null) return;
        var result = new StringBuilder("EXISTS(SELECT 1 FROM result r WHERE ").append(RESULT_OF_REVIEW);
        add(result, params, "r.outcome=:outcome", "outcome", name(filter.outcome()));
        add(result, params, "r.severity=:severity", "severity", name(filter.severity()));
        if (filter.hasProblem() != null) {
            result.append(filter.hasProblem() ? " AND " : " AND NOT ").append(RECORDED_PROBLEM);
        }
        add(
                result,
                params,
                "EXISTS(SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id"
                        + " AND m.result_id=r.id AND m.removed_at IS NULL AND m.kind=:mark)",
                "mark",
                name(filter.mark()));
        where.append(" AND ").append(result).append(")");
    }

    private static @Nullable String name(@Nullable Enum<?> value) {
        return value == null ? null : value.name();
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
