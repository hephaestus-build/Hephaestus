package de.tum.cit.aet.hephaestus.mentor.runtime;

import org.jspecify.annotations.Nullable;

/**
 * A review request's outcome codes, never text: the work comment, the advice, the contact and the team's post. Null is
 * not this owner's outcome; a personal review records {@code NOT_RUN} for each of its own that is null.
 */
public record ReviewDecision(
        @Nullable ReviewOutcome work,
        @Nullable ReviewOutcome advice,
        @Nullable ReviewOutcome contact,
        @Nullable ReviewOutcome post) {

    /** A personal decision that wrote nothing, for the one reason {@code code}. */
    static ReviewDecision silent(ReviewOutcome code) {
        return new ReviewDecision(code, code, code, null);
    }
}
