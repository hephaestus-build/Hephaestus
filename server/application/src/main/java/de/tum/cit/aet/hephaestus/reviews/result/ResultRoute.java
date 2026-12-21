package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.util.Collection;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Whether the result that a row of another module names is on a route, as Criteria: a result of the workspace, of one
 * of the route's practices. The other module passes the result ID that its row holds, so it names no entity of reviews.
 */
@NamedInterface(name = "result", propagate = false)
public final class ResultRoute {
    private ResultRoute() {}

    /**
     * Adds the result to {@code query} and matches it to {@code resultId}, {@code workspaceId} and one of
     * {@code practiceIds}. The caller keeps the workspace condition of the row that holds {@code resultId}.
     */
    public static Predicate matches(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            long workspaceId,
            Expression<UUID> resultId,
            Collection<Long> practiceIds) {
        var result = query.from(Result.class);
        return cb.and(
                cb.equal(result.get("workspaceId"), workspaceId),
                cb.equal(result.get("id"), resultId),
                result.get("practiceId").in(practiceIds));
    }
}
