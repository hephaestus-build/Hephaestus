package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import org.jspecify.annotations.Nullable;

/**
 * A review request's outcome codes, never text: the work comment, the advice, the contact and the team's post, and
 * for a refused check the step that refused it. Null is not this owner's outcome; a personal review records {@code
 * NOT_RUN} for each of its own that is null.
 */
public record ReviewDecision(
        @Nullable ReviewOutcome work,
        @Nullable ReviewOutcome advice,
        @Nullable ReviewOutcome contact,
        @Nullable ReviewOutcome post,
        @Nullable CheckRefusal workRefusal) {

    /** A refusal step goes only with {@code CHECK_REFUSED}, which always names one. */
    public ReviewDecision {
        if ((work == ReviewOutcome.CHECK_REFUSED) != (workRefusal != null))
            throw new IllegalArgumentException("A refused check names the step that refused it, and only it does");
    }

    /** A decision whose work outcome is not a refused check. */
    public ReviewDecision(
            @Nullable ReviewOutcome work,
            @Nullable ReviewOutcome advice,
            @Nullable ReviewOutcome contact,
            @Nullable ReviewOutcome post) {
        this(work, advice, contact, post, null);
    }

    /** A personal decision that wrote nothing, for the one reason {@code code}. */
    static ReviewDecision silent(ReviewOutcome code) {
        return new ReviewDecision(code, code, code, null);
    }
}
