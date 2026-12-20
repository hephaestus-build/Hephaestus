package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.NamedInterface;
import org.springframework.web.server.ResponseStatusException;

/** The team audience and version state used by shared reads. */
@NamedInterface(name = "review", propagate = false)
public final class TeamContent {
    public static final TeamContent NONE = new TeamContent(Set.of(), Set.of());
    private static final String NO_ENDED_REVIEWS = "{}";

    private final Set<UUID> teams;
    private final Set<UUID> endedReviews;
    private final String teamsParameter;
    private final String endedReviewsParameter;

    TeamContent(Set<UUID> teams, Set<UUID> endedReviews) {
        this.teams = Set.copyOf(teams);
        this.endedReviews = Set.copyOf(endedReviews);
        this.teamsParameter = TeamReaders.parameter(teams);
        this.endedReviewsParameter = TeamReaders.parameter(endedReviews);
    }

    public String teamsParameter() {
        return teamsParameter;
    }

    public String endedReviewsParameter() {
        return endedReviewsParameter;
    }

    /** Inside {@code query}: the review is the {@code TEAM} review of an ended version. */
    public Predicate endedReview(
            AbstractQuery<?> query, CriteriaBuilder cb, Expression<UUID> reviewId, Expression<Long> workspaceId) {
        return TeamReviewCriteria.reviewAmong(query, cb, reviewId, workspaceId, endedReviews);
    }

    /** Inside {@code query}: the result is from the {@code TEAM} review of an ended version. */
    public Predicate endedResult(
            AbstractQuery<?> query, CriteriaBuilder cb, Expression<UUID> resultId, Expression<Long> workspaceId) {
        return TeamReviewCriteria.resultAmong(query, cb, resultId, workspaceId, endedReviews);
    }

    public boolean shows(Review review) {
        return admits(review) && !endedReviews.contains(review.getId());
    }

    boolean admits(Review review) {
        return TeamReaders.readable(review, teams);
    }

    boolean ended(Review review) {
        return ended(review.getId());
    }

    boolean ended(UUID review) {
        return endedReviews.contains(review);
    }

    public void require(Review review) {
        if (!admits(review))
            throw new EntityNotFoundException("Review", review.getId().toString());
        if (ended(review)) throw unavailable();
    }

    /** Retry a miss without the end filter to distinguish an ended version from an unknown resource. */
    public <T> T require(Function<String, Optional<T>> find, String resource, Object id) {
        var found = find.apply(endedReviewsParameter);
        if (found.isPresent()) return found.orElseThrow();
        if (!endedReviews.isEmpty() && find.apply(NO_ENDED_REVIEWS).isPresent()) throw unavailable();
        throw new EntityNotFoundException(resource, id.toString());
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.GONE, "Evidence no longer available");
    }
}
