package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** The team audience and version state used by shared reads. */
public final class TeamContent {
    public static final TeamContent NONE = new TeamContent(Set.of(), Set.of(), Set.of());
    private static final String NO_ENDED_REVIEWS = "{}";

    private final Set<UUID> teams;
    private final Set<UUID> checkedReviews;
    private final Set<UUID> endedReviews;
    private final String teamsParameter;
    private final String endedReviewsParameter;

    TeamContent(Set<UUID> teams, Set<UUID> checkedReviews, Set<UUID> endedReviews) {
        this.teams = Set.copyOf(teams);
        this.checkedReviews = Set.copyOf(checkedReviews);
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

    public boolean shows(Review review) {
        return admits(review) && !endedReviews.contains(review.getId());
    }

    boolean admits(Review review) {
        return TeamReaders.readable(review, teams);
    }

    boolean checked(Review review) {
        return checkedReviews.contains(review.getId());
    }

    boolean ended(Review review) {
        return endedReviews.contains(review.getId());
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
