package de.tum.cit.aet.hephaestus.mentor.spi;

import org.jspecify.annotations.Nullable;

/** What a vote command left stored. */
public sealed interface VoteOutcome {
    /** The vote now stored for the answer; null when there is none. */
    record Recorded(@Nullable AnswerVote vote) implements VoteOutcome {}

    /** One fixed result for every refusal, so a caller cannot probe which answers exist or why. */
    record Unavailable() implements VoteOutcome {}

    /**
     * A writer held an authority guard through every read, so nothing changed. Not a refusal: the person can vote again
     * shortly.
     */
    record Busy() implements VoteOutcome {}
}
