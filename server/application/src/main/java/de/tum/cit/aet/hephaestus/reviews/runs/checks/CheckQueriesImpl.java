package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.ProblemQueryFilter;
import de.tum.cit.aet.hephaestus.reviews.checks.model.CheckFacts;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.About;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSort;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckQueries;
import de.tum.cit.aet.hephaestus.reviews.findings.model.Finding;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPracticeFilters;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CheckQueriesImpl implements CheckQueries {
    private final ObjectProvider<CheckFreshness> freshness;
    private final ReviewPracticeFilters practices;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private Session session() {
        return Objects.requireNonNull(entityManager).unwrap(Session.class);
    }

    private static final String CHECK_FROM = " FROM review_check r ";
    private static final String PROBLEM_JOIN = CHECK_FROM
            + " JOIN finding child ON child.check_id=r.id AND child.workspace_id=r.workspace_id AND child.problem_id IS NOT NULL ";

    private static final String INCORRECT =
            "EXISTS(SELECT 1 FROM check_mark m WHERE m.workspace_id=r.workspace_id AND m.check_id=r.id AND"
                    + " m.kind='INCORRECT' AND m.removed_at IS NULL)";
    private static final String ACCEPTED =
            "EXISTS(SELECT 1 FROM check_mark m WHERE m.workspace_id=r.workspace_id AND m.check_id=r.id AND"
                    + " m.kind='ACCEPTED' AND m.removed_at IS NULL)";
    private static final String CURRENTNESS = "CASE WHEN " + CheckRepository.REPLACED
            + " THEN 'STALE' WHEN r.practice_version_id IS NULL OR NOT ("
            + ReviewCheck.CAPTURED_PROOF_SQL
            + ") THEN 'UNVERIFIABLE' WHEN " + ReviewPracticeFilters.CURRENT_MEANING
            + " THEN 'CURRENT' ELSE 'STALE' END";

    @Override
    public Page<ReviewCheck> list(
            long workspaceId, CheckQueryFilter filter, CheckSort sort, boolean displayableOnly, Pageable page) {
        var selection = resultSelection(workspaceId, filter, displayableOnly);
        String order = switch (sort) {
            case ACTIONABILITY ->
                "coalesce(" + CheckRepository.SEVERITY_RANK + ",4),r.recorded_at DESC,r.id::text DESC";
            case OLDEST -> "r.recorded_at ASC,r.id::text ASC";
            case NEWEST -> "r.recorded_at DESC,r.id::text DESC";
        };
        long total = count(CHECK_FROM, selection);
        var rows = session()
                .createNativeQuery(
                        "SELECT r.*" + CHECK_FROM + selection.where() + " ORDER BY " + order
                                + " LIMIT :limit OFFSET :offset",
                        ReviewCheck.class)
                .setProperties(selection.params())
                .setParameter("limit", page.getPageSize())
                .setParameter("offset", page.getOffset())
                .getResultList();
        return new PageImpl<>(rows, page, total);
    }

    @Override
    public long countMatching(long workspaceId, CheckQueryFilter filter, boolean displayableOnly) {
        return count(CHECK_FROM, resultSelection(workspaceId, filter, displayableOnly));
    }

    private Selection resultSelection(long workspaceId, CheckQueryFilter filter, boolean displayableOnly) {
        var selection = selection(workspaceId, filter);
        var where = new StringBuilder(selection.where());
        if (displayableOnly) where.append(" AND r.outcome <> 'DOES_NOT_APPLY'");
        if (filter.currentness() != null)
            sourceCurrentness(workspaceId, CHECK_FROM, where, selection.params(), filter.currentness());
        return new Selection(where.toString(), selection.params());
    }

    @Override
    public long countProblems(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child) {
        return count(PROBLEM_JOIN, problemSelection(workspaceId, filter, child));
    }

    @Override
    public Page<Finding> problems(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child, Pageable page) {
        var selection = problemSelection(workspaceId, filter, child);
        long total = count(PROBLEM_JOIN, selection);
        var rows = session()
                .createNativeQuery(
                        "SELECT child.*" + PROBLEM_JOIN + selection.where()
                                + " ORDER BY "
                                + (child.sort() == ReviewListSort.OLDEST
                                        ? "r.recorded_at ASC,r.id::text ASC"
                                        : "r.recorded_at DESC,r.id::text DESC")
                                + ",child.position ASC LIMIT :limit OFFSET :offset",
                        Finding.class)
                .setProperties(selection.params())
                .setParameter("limit", page.getPageSize())
                .setParameter("offset", page.getOffset())
                .getResultList();
        return new PageImpl<>(rows, page, total);
    }

    private long count(String join, Selection selection) {
        return session()
                .createNativeQuery("SELECT count(*)" + join + selection.where(), Long.class)
                .setProperties(selection.params())
                .getSingleResult();
    }

    private Selection problemSelection(long workspaceId, CheckQueryFilter filter, ProblemQueryFilter child) {
        var s = selection(workspaceId, filter);
        var where = new StringBuilder(s.where());
        var params = new LinkedHashMap<>(s.params());
        add(where, params, "child.check_id=:checkId", "checkId", child.checkId());
        add(
                where,
                params,
                "EXISTS(SELECT 1 FROM evidence c WHERE c.workspace_id=child.workspace_id"
                        + " AND c.check_id=child.check_id AND c.problem_id=child.problem_id AND c.path=:path)",
                "path",
                child.path());
        many(
                where,
                params,
                "child.severity",
                "problemSeverity",
                child.severities() == null
                        ? null
                        : child.severities().stream().map(Enum::name).toList());
        if (child.openOnly())
            where.append(" AND NOT " + CheckRepository.REPLACED + " AND r.outcome='NOT_MET' AND NOT " + INCORRECT
                    + " AND NOT " + ACCEPTED);
        var wanted = filter.currentness();
        if (child.openOnly() && wanted != null && wanted != Currentness.CURRENT) where.append(" AND false");
        else if (child.openOnly()) sourceCurrentness(workspaceId, PROBLEM_JOIN, where, params, Currentness.CURRENT);
        else if (wanted != null) sourceCurrentness(workspaceId, PROBLEM_JOIN, where, params, wanted);
        return new Selection(where.toString(), params);
    }

    @Override
    public List<CheckFacts> forDevelopersSince(
            long workspaceId, Collection<Long> developers, Instant since, boolean currentOnly) {
        if (developers.isEmpty()) return List.of();
        var where = new StringBuilder(
                " WHERE r.workspace_id=:ws AND r.about_account_id IN (:developers) AND r.recorded_at>=:since AND "
                        + BoardAudience.CHECK);
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", workspaceId);
        params.put("developers", developers);
        params.put("since", since);
        if (currentOnly) {
            where.append(" AND NOT " + CheckRepository.REPLACED + " AND NOT ").append(INCORRECT);
            sourceCurrentness(workspaceId, CHECK_FROM, where, params, Currentness.CURRENT);
        }
        // Only the facts a history needs, with the explanation as a presence flag and the source kinds that the
        // check recorded. UUIDs compare as their text does, so the order of the earlier id::text sort is unchanged.
        List<Object[]> rows = session()
                .createNativeQuery(
                        "SELECT r.id,r.workspace_id,r.review_id,r.practice_id,"
                                + "r.practice_version_id,r.item_id,r.revision,r.about_account_id,r.about_role,r.outcome,"
                                + "r.summary,r.recorded_at,r.explanation IS NOT NULL,"
                                + "r.source_kinds"
                                + CHECK_FROM + where + " ORDER BY r.recorded_at DESC,r.id DESC",
                        Object[].class)
                .setProperties(params)
                .getResultList();
        return rows.stream().map(CheckQueriesImpl::facts).toList();
    }

    private static List<String> kinds(Object array) {
        if (array instanceof String[] values) return List.of(values);
        try {
            return List.of((String[]) ((Array) array).getArray());
        } catch (SQLException unreadable) {
            throw new IllegalStateException("The recorded source kinds cannot be read", unreadable);
        }
    }

    private static CheckFacts facts(Object[] row) {
        return new CheckFacts(
                (UUID) row[0],
                ((Number) row[1]).longValue(),
                (UUID) row[2],
                ((Number) row[3]).longValue(),
                row[4] == null ? null : ((Number) row[4]).longValue(),
                ((Number) row[5]).longValue(),
                (String) row[6],
                new About(row[7] == null ? null : ((Number) row[7]).longValue(), (String) row[8]),
                CheckOutcome.valueOf((String) row[9]),
                (String) row[10],
                instant(row[11]),
                (Boolean) row[12],
                row[13] == null ? null : kinds(row[13]));
    }

    private static Instant instant(Object value) {
        return value instanceof Instant instant ? instant : ((Timestamp) value).toInstant();
    }

    @Override
    public Map<UUID, PlaceOnWork> placesOnWork(long workspaceId, long developerId, Collection<UUID> reviewIds) {
        if (reviewIds.isEmpty()) return Map.of();
        // Numbered over the developer's reviews of the listed reviews' works only, in the order the
        // list sorts reviews by, so a page reads its own works and nothing else.
        List<Object[]> rows = session()
                .createNativeQuery(
                        "SELECT placed.id,placed.position,placed.total FROM (SELECT rv.id,"
                                + " row_number() OVER (PARTITION BY rv.item_id ORDER BY rv.created_at,rv.id::text)"
                                + " AS position,count(*) OVER (PARTITION BY rv.item_id) AS total FROM review rv"
                                + " WHERE rv.workspace_id=:ws AND " + BoardAudience.REVIEW_RV
                                + " AND rv.item_id IN (SELECT listed.item_id FROM review"
                                + " listed WHERE listed.workspace_id=:ws AND listed.id IN (:reviews)) AND EXISTS(SELECT 1"
                                + CHECK_FROM
                                + "WHERE r.workspace_id=:ws AND r.review_id=rv.id AND r.about_account_id=:developer))"
                                + " placed WHERE placed.id IN (:reviews)",
                        Object[].class)
                .setParameter("ws", workspaceId)
                .setParameter("developer", developerId)
                .setParameterList("reviews", reviewIds)
                .getResultList();
        return rows.stream()
                .collect(Collectors.toMap(
                        row -> (UUID) row[0],
                        row -> new PlaceOnWork(((Number) row[1]).intValue(), ((Number) row[2]).intValue())));
    }

    @Override
    public List<Long> developersSince(long workspaceId, Instant since) {
        return session()
                .createNativeQuery(
                        "SELECT DISTINCT r.about_account_id FROM review_check r WHERE r.workspace_id=:ws"
                                + " AND r.about_account_id IS NOT NULL AND r.recorded_at>=:since AND "
                                + BoardAudience.CHECK,
                        Long.class)
                .setParameter("ws", workspaceId)
                .setParameter("since", since)
                .getResultList();
    }

    @Override
    public List<ReviewCheck> ordered(long workspaceId, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        var loaded = session()
                .createNativeQuery(
                        "SELECT * FROM review_check WHERE workspace_id=:ws AND id IN (:ids)", ReviewCheck.class)
                .setParameter("ws", workspaceId)
                .setParameterList("ids", ids)
                .getResultStream()
                .collect(Collectors.toMap(ReviewCheck::getId, r -> r));
        return ids.stream().map(loaded::get).filter(Objects::nonNull).toList();
    }

    /** Freshness is read before LIMIT and count, so a filtered page agrees with every row it renders. */
    private void sourceCurrentness(
            long workspaceId, String joined, StringBuilder where, Map<String, Object> params, Currentness wanted) {
        practices.bindCurrentPins(workspaceId, joined, where, params);
        var candidates = session()
                .createNativeQuery(
                        "SELECT DISTINCT r.id,r.workspace_id,r.review_id,r.practice_id,r.item_id" + joined + where
                                + " AND (" + CURRENTNESS + ")='CURRENT'",
                        CheckFreshness.Claim.class)
                .setProperties(params)
                .getResultList();
        var matching = freshness.getObject().currentness(workspaceId, candidates).entrySet().stream()
                .filter(entry -> entry.getValue() == wanted)
                .map(Map.Entry::getKey)
                .toList();
        // Only rows that passed the SQL checks reached the source check. A source can make one
        // of those rows stale or unverifiable, but it cannot make a rejected row current.
        params.put("sourceIds", matching.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}")));
        where.append(" AND ((")
                .append(CURRENTNESS)
                .append(")='")
                .append(wanted.name())
                .append("'")
                .append(wanted == Currentness.CURRENT ? " AND " : " OR ")
                .append("r.id = ANY(CAST(:sourceIds AS uuid[])))");
    }

    private Selection selection(long ws, CheckQueryFilter f) {
        var where = new StringBuilder(" WHERE r.workspace_id=:ws AND ")
                .append(f.staff() ? BoardAudience.STAFF_CHECK : BoardAudience.CHECK);
        var params = new LinkedHashMap<String, Object>();
        params.put("ws", ws);
        add(where, params, "r.review_id=:reviewId", "reviewId", f.reviewId());
        add(where, params, "r.item_id=:itemId", "itemId", f.itemId());
        add(where, params, "r.item_kind=:itemKind", "itemKind", f.itemKind());
        practices.bySlug(ws, f.practiceSlug(), f.groupSlug(), "r.practice_id", where, params);
        add(where, params, "r.about_account_id=:developerId", "developerId", f.developerId());
        add(where, params, "r.recorded_at>=:from", "from", f.from());
        add(where, params, "r.recorded_at<:to", "to", f.to());
        many(
                where,
                params,
                "r.outcome",
                "outcomes",
                f.outcomes() == null
                        ? null
                        : f.outcomes().stream().map(Enum::name).toList());
        many(
                where,
                params,
                CheckRepository.SEVERITY,
                "severities",
                f.severities() == null
                        ? null
                        : f.severities().stream().map(Enum::name).toList());
        if (f.markedIncorrect() != null) where.append(" AND " + (f.markedIncorrect() ? "" : "NOT ") + INCORRECT);
        if (f.accepted() != null) where.append(" AND " + (f.accepted() ? "" : "NOT ") + ACCEPTED);
        return new Selection(where.toString(), params);
    }

    private static void add(
            StringBuilder where, Map<String, Object> params, String clause, String name, @Nullable Object value) {
        if (value != null) {
            where.append(" AND " + clause);
            params.put(name, value);
        }
    }

    private static void many(
            StringBuilder where, Map<String, Object> params, String column, String name, @Nullable List<?> values) {
        if (values != null && !values.isEmpty()) add(where, params, column + " IN (:" + name + ")", name, values);
    }

    private record Selection(String where, Map<String, Object> params) {}
}
