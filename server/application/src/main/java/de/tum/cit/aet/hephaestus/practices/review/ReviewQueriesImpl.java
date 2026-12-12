package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewQueueState;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public class ReviewQueriesImpl implements ReviewQueries {
    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Page<Review> search(
            long ws,
            ReviewFilterParams filter,
            @Nullable UUID setupId,
            @Nullable Long trialRequesterId,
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

    private static Selection selection(
            long ws,
            ReviewFilterParams filter,
            @Nullable UUID setupId,
            @Nullable Long trialRequesterId,
            TeamContent content) {
        var where = new StringBuilder(" WHERE q.workspace_id=:ws");
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        add(where, params, "q.id=:id", "id", filter.reviewId());
        add(where, params, "q.item_id=:item", "item", filter.itemId());
        add(where, params, "q.setup_id=:setup", "setup", setupId);
        add(
                where,
                params,
                "(q.origin<>'TRIAL' OR q.requested_by_id=:trialRequester)",
                "trialRequester",
                trialRequesterId);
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
            var basis = new StringBuilder("EXISTS(SELECT 1 FROM result r JOIN practice p ON p.id=r.practice_id AND"
                    + " p.workspace_id=r.workspace_id LEFT JOIN practice_group g ON g.id=p.group_id AND"
                    + " g.workspace_id=p.workspace_id WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id AND"
                    + " NOT EXISTS(SELECT 1 FROM result_mark m WHERE m.workspace_id=r.workspace_id AND"
                    + " m.result_id=r.id AND m.kind='INCORRECT' AND m.removed_at IS NULL)"
                    // A filter by practice would otherwise tell which practices a team review judged to a reader
                    // who may not read the team.
                    + " AND " + TeamAudience.RESULT_READABLE);
            params.put("endedReviews", content.endedReviewsParameter());
            add(basis, params, "p.slug=:practice", "practice", filter.practiceSlug());
            add(basis, params, "g.slug=:group", "group", filter.groupSlug());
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
