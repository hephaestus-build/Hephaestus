package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.util.Collection;
import java.util.UUID;
import org.springframework.modulith.NamedInterface;

/**
 * Whether the check that a row of another module names is on a route, as Criteria: a check of the workspace, of one
 * of the route's practices. The other module passes the check ID that its row holds, so it names no entity of reviews.
 */
@NamedInterface(name = "check", propagate = false)
public final class CheckRoute {
    private CheckRoute() {}

    /**
     * Adds the check to {@code query} and matches it to {@code checkId}, {@code workspaceId} and one of
     * {@code practiceIds}. The caller keeps the workspace condition of the row that holds {@code checkId}.
     */
    public static Predicate matches(
            AbstractQuery<?> query,
            CriteriaBuilder cb,
            long workspaceId,
            Expression<UUID> checkId,
            Collection<Long> practiceIds) {
        var check = query.from(ReviewCheck.class);
        return cb.and(
                cb.equal(check.get("workspaceId"), workspaceId),
                cb.equal(check.get("id"), checkId),
                check.get("practiceId").in(practiceIds));
    }
}
