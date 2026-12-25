package de.tum.cit.aet.hephaestus.reviews.review;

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

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Review> search(
            long ws,
            ReviewFilterParams filter,
            @Nullable UUID setupId,
            long trialRequesterId,
            TeamContent content,
            Pageable page) {
        var selection = selection(ws, filter, setupId, trialRequesterId, content);
        long total = count(selection);
        var rows = session()
                .createNativeQuery(
                        "SELECT q.* FROM review q" + selection.where()
                                + " ORDER BY "
                                // A hidden review sorts by its UTC day, then by its random id (ADR 0125 decision
                                // 14).
                                + TeamAudience.REVIEW_LISTED_AT
                                + (filter.sort() == ReviewListSort.OLDEST
                                        ? " ASC,q.id::text ASC"
                                        : " DESC,q.id::text DESC")
                                + " LIMIT :limit OFFSET :offset",
                        Review.class)
                .setProperties(selection.params())
                .setParameter("limit", page.getPageSize())
                .setParameter("offset", page.getOffset())
                .getResultList();
        return new PageImpl<>(rows, page, total);
    }

    @Override
    public long countMatching(long ws, ReviewFilterParams filter, long trialRequesterId, TeamContent content) {
        return count(selection(ws, filter, null, trialRequesterId, content));
    }

    private long count(Selection selection) {
        return session()
                .createNativeQuery("SELECT count(*) FROM review q" + selection.where(), Long.class)
                .setProperties(selection.params())
                .getSingleResult();
    }

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private Selection selection(
            long ws, ReviewFilterParams filter, @Nullable UUID setupId, long trialRequesterId, TeamContent content) {
        var where = new StringBuilder(" WHERE q.workspace_id=:ws AND (q." + ReviewRepository.REVIEWED_WORK
                + " OR q.requested_by_id=:trialRequester)");
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        params.put("trialRequester", trialRequesterId);
        add(where, params, "q.id=:id", "id", filter.reviewId());
        add(where, params, "q.item_id=:item", "item", filter.itemId());
        add(where, params, "q.setup_id=:setup", "setup", setupId);
        add(
                where,
                params,
                "q.kind=:kind",
                "kind",
                filter.kind() == null ? null : filter.kind().name());
        params.put("readableTeams", content.teamsParameter());
        // A window matches a hidden review by its UTC day only, as the list sorts it. The plain bounds on created_at
        // follow from the day bounds, so they drop no hidden review.
        var from = filter.from();
        var to = filter.to();
        add(where, params, "q.created_at>=:from AND " + TeamAudience.REVIEW_LISTED_AT + ">=:from", "from", from);
        if (to != null) {
            add(
                    where,
                    params,
                    "q.created_at<:toDayEnd",
                    "toDayEnd",
                    ReviewContentStates.day(to).plus(1, ChronoUnit.DAYS));
            add(where, params, TeamAudience.REVIEW_LISTED_AT + "<:to", "to", to);
        }
        if (filter.status() != null && !filter.status().isEmpty()) {
            add(
                    where,
                    params,
                    "q.status IN (:statuses)",
                    "statuses",
                    filter.status().stream().map(Enum::name).toList());
        }
        if (filter.queueState() != null)
            where.append(" AND EXISTS(SELECT 1 FROM review_job j JOIN agent_run r ON r.id=j.run_id"
                    + " AND r.workspace_id=j.workspace_id WHERE j.workspace_id=q.workspace_id AND"
                    + " j.review_id=q.id AND " + queueStatePredicate(filter.queueState()) + ")");
        if (filter.practiceSlug() != null || filter.groupSlug() != null) {
            var basis = new StringBuilder(
                    "EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id"
                            // An incorrect mark does not change the match: on a personal review the filter would
                            // tell staff the practice whose observation is marked, which the observation's own
                            // route does not show.
                            // A practice filter must not reveal what a team review judged to a reader
                            // who may not read that team.
                            + " AND " + TeamAudience.RESULT_READABLE);
            params.put("endedReviews", content.endedReviewsParameter());
            practices.bySlug(ws, filter.practiceSlug(), filter.groupSlug(), "r.practice_id", basis, params);
            where.append(" AND " + basis + ")");
        }
        return new Selection(where.toString(), params);
    }

    private record Selection(String where, Map<String, Object> params) {}

    /**
     * The queue's own split of a job, as {@code ReviewRuntimeRepository#queueCountsAt} counts it, so a
     * figure of the queue and the list it opens agree.
     */
    static String queueStatePredicate(ReviewQueueState state) {
        return switch (state) {
            case WAITING -> "j.status='QUEUED' AND (r.hold_reason IS NULL OR r.hold_reason<>'BUDGET')";
            case HELD -> "j.status='QUEUED' AND r.hold_reason='BUDGET'";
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
